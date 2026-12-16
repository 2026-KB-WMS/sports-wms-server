package com.kb.wms.inventory.adapter.out.persistence;

import java.util.Map;
import java.util.TreeMap;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.kb.wms.inventory.domain.enums.QualityStatus;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

/**
 * SKU×창고 재고 합계(inventory_sku_summary)에 재고 행·로트 상태 변경의 차이를 더한다(ADR-036).
 *
 * <p>차이는 트랜잭션 동안 모아 두었다가 커밋 직전에 (sku_id, warehouse_id) 순서로 한 번씩 반영한다.
 * 바로 반영하면 여러 SKU를 다루는 두 트랜잭션이 합계 행을 서로 다른 순서로 잠가 데드락이 날 수 있다.
 * 합계 행은 잠금 순서의 맨 끝(구역 → 로트 → 재고 행 → SKU → 합계 → 재고 부족)이고, 커밋까지 잠깐만 잡힌다.
 * 가용 수량이 바뀐 (SKU, 창고)는 반영한 뒤 재고 부족 테이블도 다시 계산한다(ADR-040).
 */
@Component
@RequiredArgsConstructor
public class InventorySkuSummaryRecorder {

    private static final Object PENDING_KEY = InventorySkuSummaryRecorder.class;

    private static final String UPDATE = """
            update inventory_sku_summary
            set total_quantity = total_quantity + ?, available_quantity = available_quantity + ?,
                allocated_quantity = allocated_quantity + ?, defective_quantity = defective_quantity + ?
            where sku_id = ? and warehouse_id = ?""";

    private static final String INSERT = """
            insert into inventory_sku_summary
                (sku_id, warehouse_id, total_quantity, available_quantity, allocated_quantity, defective_quantity)
            values (?, ?, ?, ?, ?, ?)""";

    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;
    private final InventoryLowStockRecorder lowStockRecorder;

    /** 재고 행 하나가 합계에 보태는 값. 가용은 품질·로트 상태가 모두 AVAILABLE일 때만 센다(조회 쿼리와 같은 기준). */
    public static Delta contribution(long onHand, long allocated, QualityStatus quality, boolean lotAvailable) {
        return new Delta(onHand,
                quality == QualityStatus.AVAILABLE && lotAvailable ? onHand - allocated : 0,
                allocated,
                quality == QualityStatus.DEFECTIVE ? onHand : 0);
    }

    /**
     * 차이를 모은다. {@code newRow}이면 차이가 0이어도 합계 행을 만든다(그 창고에 SKU 재고 행이 생겼다는 표시).
     * 트랜잭션 밖이면 바로 반영한다.
     */
    public void add(Long skuId, Long warehouseId, Delta delta, boolean newRow) {
        if (delta.isZero() && !newRow) {
            return;
        }
        Key key = new Key(skuId, warehouseId);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            apply(key, delta);
            refreshLowStock(key, delta);
            return;
        }
        pending().merge(key, delta, Delta::plus);
    }

    /** 모아 둔 차이를 반영한다. 커밋 직전에 불리고, 롤백되는 테스트 트랜잭션에서 합계를 확인할 때도 직접 부른다. */
    public void applyPending() {
        @SuppressWarnings("unchecked")
        Map<Key, Delta> pending = (Map<Key, Delta>) TransactionSynchronizationManager.getResource(PENDING_KEY);
        if (pending == null || pending.isEmpty()) {
            return;
        }
        // 다른 행의 변경을 먼저 내보내, 합계 행이 이 트랜잭션에서 마지막으로 잠기게 한다.
        entityManager.flush();
        // 안전 재고를 바꾸는 트랜잭션과 잠금 순서를 맞추려고 SKU 행을 합계보다 먼저 잠근다(ADR-040).
        lowStockRecorder.lockSkus(pending.keySet().stream().map(Key::skuId).distinct().toList());
        pending.forEach(this::apply);
        pending.forEach(this::refreshLowStock);
        pending.clear();
    }

    private Map<Key, Delta> pending() {
        @SuppressWarnings("unchecked")
        Map<Key, Delta> pending = (Map<Key, Delta>) TransactionSynchronizationManager.getResource(PENDING_KEY);
        if (pending == null) {
            Map<Key, Delta> created = new TreeMap<>();
            TransactionSynchronizationManager.bindResource(PENDING_KEY, created);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    applyPending();
                }

                @Override
                public void afterCompletion(int status) {
                    TransactionSynchronizationManager.unbindResourceIfPossible(PENDING_KEY);
                }
            });
            return created;
        }
        return pending;
    }

    private void refreshLowStock(Key key, Delta d) {
        if (d.available() != 0) {
            lowStockRecorder.refresh(key.skuId(), key.warehouseId());
        }
    }

    private void apply(Key key, Delta d) {
        if (update(key, d) > 0) {
            return;
        }
        try {
            jdbcTemplate.update(INSERT, key.skuId(), key.warehouseId(), d.total(), d.available(), d.allocated(),
                    d.defective());
        } catch (DuplicateKeyException e) {
            // 같은 (SKU, 창고)의 첫 재고가 다른 트랜잭션에서 동시에 생겨 그쪽이 먼저 행을 만들었다.
            update(key, d);
        }
    }

    private int update(Key key, Delta d) {
        return jdbcTemplate.update(UPDATE, d.total(), d.available(), d.allocated(), d.defective(),
                key.skuId(), key.warehouseId());
    }

    record Key(Long skuId, Long warehouseId) implements Comparable<Key> {
        @Override
        public int compareTo(Key o) {
            int c = skuId.compareTo(o.skuId);
            return c != 0 ? c : warehouseId.compareTo(o.warehouseId);
        }
    }

    public record Delta(long total, long available, long allocated, long defective) {

        public Delta minus(Delta o) {
            return new Delta(total - o.total, available - o.available, allocated - o.allocated,
                    defective - o.defective);
        }

        Delta plus(Delta o) {
            return new Delta(total + o.total, available + o.available, allocated + o.allocated,
                    defective + o.defective);
        }

        boolean isZero() {
            return total == 0 && available == 0 && allocated == 0 && defective == 0;
        }
    }
}
