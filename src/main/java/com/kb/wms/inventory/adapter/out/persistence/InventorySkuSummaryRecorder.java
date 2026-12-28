package com.kb.wms.inventory.adapter.out.persistence;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.kb.wms.inventory.domain.enums.LotStatus;
import com.kb.wms.inventory.domain.enums.QualityStatus;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

/**
 * SKU×창고 재고 합계(inventory_sku_summary, ADR-036)와 구역×SKU 재고 합계(inventory_section_summary, ADR-041)에
 * 재고 행·로트 상태 변경의 차이를 더한다.
 *
 * <p>차이는 트랜잭션 동안 모아 두었다가 커밋 직전에 키 순서로 한 번씩 반영한다. SKU×창고 합계는 (sku_id, warehouse_id),
 * 구역 합계는 (section_id, sku_id) 순서다. 바로 반영하면 여러 SKU를 다루는 두 트랜잭션이 합계 행을 서로 다른 순서로
 * 잠가 데드락이 날 수 있다. 합계 행은 잠금 순서의 끝(구역 → 로트 → 재고 행 → SKU → SKU×창고 합계 → 구역 합계
 * → 재고 부족)이고, 커밋까지 잠깐만 잡힌다.
 * 가용 수량이 바뀐 (SKU, 창고)는 반영한 뒤 재고 부족 테이블도 다시 계산한다(ADR-040).
 */
@Component
@RequiredArgsConstructor
public class InventorySkuSummaryRecorder {

    private static final Object PENDING_KEY = InventorySkuSummaryRecorder.class;

    /**
     * 이보다 적으면 한 건씩 보낸다. MySQL 드라이버는 묶음마다 왕복 4회(읽기 전용 확인 2회, 다중 문장 켜고 끄기)를
     * 더 쓰고 합계 행 확인에도 1회가 들어, 6건까지는 묶어도 왕복이 줄지 않는다.
     */
    static final int MIN_BATCH_SIZE = 7;

    private static final String UPDATE = """
            update inventory_sku_summary
            set total_quantity = total_quantity + ?, available_quantity = available_quantity + ?,
                allocated_quantity = allocated_quantity + ?, defective_quantity = defective_quantity + ?,
                sound_quantity = sound_quantity + ?, quarantined_quantity = quarantined_quantity + ?,
                disposed_quantity = disposed_quantity + ?, expired_quantity = expired_quantity + ?
            where sku_id = ? and warehouse_id = ?""";

    private static final String INSERT_EMPTY = """
            insert into inventory_sku_summary
                (sku_id, warehouse_id, total_quantity, available_quantity, allocated_quantity, defective_quantity,
                 sound_quantity, quarantined_quantity, disposed_quantity, expired_quantity)
            values (?, ?, 0, 0, 0, 0, 0, 0, 0, 0)""";

    private static final String SECTION_UPDATE = """
            update inventory_section_summary
            set total_quantity = total_quantity + ?, available_quantity = available_quantity + ?,
                allocated_quantity = allocated_quantity + ?, defective_quantity = defective_quantity + ?
            where section_id = ? and sku_id = ?""";

    private static final String SECTION_INSERT = """
            insert into inventory_section_summary
                (section_id, sku_id, total_quantity, available_quantity, allocated_quantity, defective_quantity)
            values (?, ?, ?, ?, ?, ?)""";

    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;
    private final InventoryLowStockRecorder lowStockRecorder;

    /**
     * 재고 행 하나가 합계에 보태는 값. 가용은 품질·로트 상태가 모두 AVAILABLE일 때만 센다(조회 쿼리와 같은 기준).
     * 정상·격리·폐기·만료는 SKU×창고 합계에만 있는 보유 수량 분류다(ADR-043): 로트 상태가 우선이고, 가용 로트 중
     * 품질 가용인 보유 수량이 정상이다. 그래서 가용 로트의 불량은 총 - 정상 - 격리 - 폐기 - 만료로 구한다.
     */
    public static Delta contribution(long onHand, long allocated, QualityStatus quality, LotStatus lotStatus) {
        boolean lotAvailable = lotStatus == LotStatus.AVAILABLE;
        return new Delta(onHand,
                quality == QualityStatus.AVAILABLE && lotAvailable ? onHand - allocated : 0,
                allocated,
                quality == QualityStatus.DEFECTIVE ? onHand : 0,
                quality == QualityStatus.AVAILABLE && lotAvailable ? onHand : 0,
                lotStatus == LotStatus.QUARANTINED ? onHand : 0,
                lotStatus == LotStatus.DISPOSED ? onHand : 0,
                lotStatus == LotStatus.EXPIRED ? onHand : 0);
    }

    /**
     * 재고 행 하나의 차이를 SKU×창고 합계와 구역 합계에 모은다. {@code newRow}이면 차이가 0이어도 두 합계 행을
     * 만든다(그 창고·구역에 SKU 재고 행이 생겼다는 표시). 트랜잭션 밖이면 바로 반영한다.
     */
    public void add(Long skuId, Long sectionId, Delta delta, boolean newRow) {
        if (delta.isZero() && !newRow) {
            return;
        }
        SectionKey sectionKey = new SectionKey(sectionId, skuId);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            Key key = new Key(skuId, findWarehouseIds(List.of(sectionId)).get(sectionId));
            apply(key, delta);
            applySection(sectionKey, delta);
            refreshLowStock(key, delta);
            return;
        }
        pending().merge(sectionKey, delta, Delta::plus);
    }

    /** 모아 둔 차이를 반영한다. 커밋 직전에 불리고, 롤백되는 테스트 트랜잭션에서 합계를 확인할 때도 직접 부른다. */
    public void applyPending() {
        Map<SectionKey, Delta> pending = currentPending();
        if (pending == null || pending.isEmpty()) {
            return;
        }
        // 다른 행의 변경을 먼저 내보내, 합계 행이 이 트랜잭션에서 마지막으로 잠기게 한다.
        entityManager.flush();
        Map<Key, Delta> bySku = sumBySkuAndWarehouse(pending);
        // 안전 재고를 바꾸는 트랜잭션과 잠금 순서를 맞추려고 SKU 행을 합계보다 먼저 잠근다(ADR-040).
        lowStockRecorder.lockSkus(bySku.keySet().stream().map(Key::skuId).distinct().toList());
        applyAll(bySku);
        applyAllSections(pending);
        lowStockRecorder.refreshAll(bySku.entrySet().stream()
                .filter(e -> e.getValue().available() != 0).map(Map.Entry::getKey).toList());
        pending.clear();
    }

    /** 구역별로 모은 차이를 SKU×창고로 합친다. 창고는 여기서 한 번에 조회해, 재고 행을 저장할 때마다 읽지 않는다. */
    private Map<Key, Delta> sumBySkuAndWarehouse(Map<SectionKey, Delta> pending) {
        Map<Long, Long> warehouseIds = findWarehouseIds(
                pending.keySet().stream().map(SectionKey::sectionId).distinct().toList());
        Map<Key, Delta> bySku = new TreeMap<>();
        pending.forEach((key, delta) ->
                bySku.merge(new Key(key.skuId(), warehouseIds.get(key.sectionId())), delta, Delta::plus));
        return bySku;
    }

    private Map<Long, Long> findWarehouseIds(List<Long> sectionIds) {
        String in = String.join(",", sectionIds.stream().map(id -> "?").toList());
        Map<Long, Long> warehouseIds = new HashMap<>();
        jdbcTemplate.query("select section_id, warehouse_id from warehouse_section where section_id in (" + in + ")",
                rs -> {
                    warehouseIds.put(rs.getLong(1), rs.getLong(2));
                }, sectionIds.toArray());
        return warehouseIds;
    }

    /** 트랜잭션 동안 구역×SKU별로 모은 차이. */
    @SuppressWarnings("unchecked")
    private static Map<SectionKey, Delta> currentPending() {
        return (Map<SectionKey, Delta>) TransactionSynchronizationManager.getResource(PENDING_KEY);
    }

    private Map<SectionKey, Delta> pending() {
        Map<SectionKey, Delta> pending = currentPending();
        if (pending == null) {
            Map<SectionKey, Delta> created = new TreeMap<>();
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

    /**
     * 합계 행이 모두 있으면 UPDATE를 키 순서 그대로 묶어 보낸다. 없는 행이 하나라도 있으면 전부 한 건씩 처리한다.
     * 없는 행만 나중에 만들면 합계 행을 잠그는 순서가 키 순서와 달라져 데드락이 날 수 있다.
     */
    private void applyAll(Map<Key, Delta> deltas) {
        if (deltas.size() < MIN_BATCH_SIZE || !allExist("inventory_sku_summary", "sku_id, warehouse_id",
                deltas.keySet().stream().map(k -> new Object[] {k.skuId(), k.warehouseId()}).toList())) {
            deltas.forEach(this::apply);
            return;
        }
        jdbcTemplate.batchUpdate(UPDATE,
                deltas.entrySet().stream().map(e -> updateArgs(e.getKey(), e.getValue())).toList());
    }

    /** {@link #applyAll}의 구역 합계 판. */
    private void applyAllSections(Map<SectionKey, Delta> deltas) {
        if (deltas.size() < MIN_BATCH_SIZE || !allExist("inventory_section_summary", "section_id, sku_id",
                deltas.keySet().stream().map(k -> new Object[] {k.sectionId(), k.skuId()}).toList())) {
            deltas.forEach(this::applySection);
            return;
        }
        jdbcTemplate.batchUpdate(SECTION_UPDATE,
                deltas.entrySet().stream().map(e -> updateSectionArgs(e.getKey(), e.getValue())).toList());
    }

    /** 합계 행은 한 번 생기면 지우지 않으므로, 잠그지 않고 확인해도 뒤의 UPDATE 때까지 유효하다. */
    private boolean allExist(String table, String keyColumns, List<Object[]> keys) {
        String in = String.join(",", keys.stream().map(k -> "(?, ?)").toList());
        Long count = jdbcTemplate.queryForObject(
                "select count(*) from " + table + " where (" + keyColumns + ") in (" + in + ")", Long.class,
                keys.stream().flatMap(Arrays::stream).toArray());
        return count != null && count == keys.size();
    }

    private void apply(Key key, Delta d) {
        if (update(key, d) > 0) {
            return;
        }
        insertEmpty(key);
        update(key, d);
    }

    /**
     * 같은 (SKU, 창고)의 첫 재고가 다른 트랜잭션에서 동시에 생기면 그쪽이 만든 행을 그대로 쓴다.
     * MySQL의 INSERT는 중복 키를 만나면 그 행에 공유 잠금을 남겨, 셋 이상이 겹치면 이어지는 UPDATE에서 데드락이 난다.
     * ON DUPLICATE KEY UPDATE는 배타 잠금을 잡아 차례로 기다린다(#450). 테스트 DB(H2)는 이 구문이 없다.
     */
    private void insertEmpty(Key key) {
        if (lowStockRecorder.isMySql()) {
            jdbcTemplate.update(INSERT_EMPTY + " on duplicate key update sku_id = sku_id", key.skuId(), key.warehouseId());
            return;
        }
        try {
            jdbcTemplate.update(INSERT_EMPTY, key.skuId(), key.warehouseId());
        } catch (DuplicateKeyException e) {
            // 이미 있는 행을 쓴다.
        }
    }

    private int update(Key key, Delta d) {
        return jdbcTemplate.update(UPDATE, updateArgs(key, d));
    }

    private static Object[] updateArgs(Key key, Delta d) {
        return new Object[] {d.total(), d.available(), d.allocated(), d.defective(),
                d.sound(), d.quarantined(), d.disposed(), d.expired(), key.skuId(), key.warehouseId()};
    }

    private void applySection(SectionKey key, Delta d) {
        if (updateSection(key, d) > 0) {
            return;
        }
        try {
            jdbcTemplate.update(SECTION_INSERT, key.sectionId(), key.skuId(), d.total(), d.available(), d.allocated(),
                    d.defective());
        } catch (DuplicateKeyException e) {
            // 같은 (구역, SKU)의 첫 재고가 다른 트랜잭션에서 동시에 생겨 그쪽이 먼저 행을 만들었다.
            updateSection(key, d);
        }
    }

    private int updateSection(SectionKey key, Delta d) {
        return jdbcTemplate.update(SECTION_UPDATE, updateSectionArgs(key, d));
    }

    private static Object[] updateSectionArgs(SectionKey key, Delta d) {
        return new Object[] {d.total(), d.available(), d.allocated(), d.defective(), key.sectionId(), key.skuId()};
    }

    record Key(Long skuId, Long warehouseId) implements Comparable<Key> {
        @Override
        public int compareTo(Key o) {
            int c = skuId.compareTo(o.skuId);
            return c != 0 ? c : warehouseId.compareTo(o.warehouseId);
        }
    }

    record SectionKey(Long sectionId, Long skuId) implements Comparable<SectionKey> {
        @Override
        public int compareTo(SectionKey o) {
            int c = sectionId.compareTo(o.sectionId);
            return c != 0 ? c : skuId.compareTo(o.skuId);
        }
    }

    /** 합계 차이. 정상·격리·폐기·만료는 SKU×창고 합계에만 반영하고 구역 합계는 앞의 네 값만 쓴다. */
    public record Delta(long total, long available, long allocated, long defective,
                        long sound, long quarantined, long disposed, long expired) {

        public Delta minus(Delta o) {
            return new Delta(total - o.total, available - o.available, allocated - o.allocated,
                    defective - o.defective, sound - o.sound, quarantined - o.quarantined,
                    disposed - o.disposed, expired - o.expired);
        }

        Delta plus(Delta o) {
            return new Delta(total + o.total, available + o.available, allocated + o.allocated,
                    defective + o.defective, sound + o.sound, quarantined + o.quarantined,
                    disposed + o.disposed, expired + o.expired);
        }

        boolean isZero() {
            return total == 0 && available == 0 && allocated == 0 && defective == 0
                    && sound == 0 && quarantined == 0 && disposed == 0 && expired == 0;
        }
    }
}
