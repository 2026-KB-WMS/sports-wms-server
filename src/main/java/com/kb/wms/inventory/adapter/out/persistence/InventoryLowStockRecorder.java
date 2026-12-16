package com.kb.wms.inventory.adapter.out.persistence;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.kb.wms.inventory.application.port.out.InventoryLowStockRepository;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

/**
 * 재고 부족 테이블(inventory_low_stock)을 지금 합계·안전 재고·SKU 상태로 다시 계산한다(ADR-040).
 *
 * <p>잠금 순서는 SKU 행 → 합계 행 → 부족 행이다. 재고 쪽은 합계를 반영하기 전에 SKU 행을 공유 잠금하고({@link #lockSkus}),
 * 상품 쪽은 SKU 행을 고친 뒤(배타 잠금) 계산한다. 그래서 같은 SKU의 재고 변경과 안전 재고 변경이 서로를 기다리기만 하고
 * 데드락이 나지 않으며, 늦게 커밋하는 쪽이 앞의 값을 보고 계산한다.
 */
@Component
@RequiredArgsConstructor
public class InventoryLowStockRecorder implements InventoryLowStockRepository {

    private static final String INSERT = """
            insert into inventory_low_stock (warehouse_id, sku_id, available_quantity, shortage_quantity)
            select w.warehouse_id, s.sku_id, coalesce(iss.available_quantity, 0),
                   s.safety_stock_quantity - coalesce(iss.available_quantity, 0)
            from product_sku s
            cross join warehouse w
            left join inventory_sku_summary iss on iss.sku_id = s.sku_id and iss.warehouse_id = w.warehouse_id
            where s.status = 'ACTIVE'
              and s.safety_stock_quantity > 0
              and coalesce(iss.available_quantity, 0) < s.safety_stock_quantity""";

    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;

    /** MySQL이면 공유 잠금(for share). 테스트 DB(H2)는 이 구문이 없어 배타 잠금으로 대신한다. */
    private volatile String lockClause;

    @Override
    public void refresh(Long skuId, Long warehouseId) {
        // 같은 트랜잭션에서 고친 SKU·창고·합계를 계산에 넣고, SKU 행 잠금을 계산보다 먼저 잡는다.
        // 트랜잭션 밖(합계를 바로 반영하는 경우)에는 내보낼 변경이 없다.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            entityManager.flush();
        }
        StringBuilder delete = new StringBuilder("delete from inventory_low_stock where 1 = 1");
        StringBuilder insert = new StringBuilder(INSERT);
        List<Object> args = new ArrayList<>();
        if (skuId != null) {
            delete.append(" and sku_id = ?");
            insert.append(" and s.sku_id = ?");
            args.add(skuId);
        }
        if (warehouseId != null) {
            delete.append(" and warehouse_id = ?");
            insert.append(" and w.warehouse_id = ?");
            args.add(warehouseId);
        }
        jdbcTemplate.update(delete.toString(), args.toArray());
        jdbcTemplate.update(insert.toString(), args.toArray());
    }

    /** 합계를 반영하기 전에 SKU 행을 ID 순서로 잠근다. 상품 쪽의 안전 재고 변경과 잠금 순서를 맞춘다. */
    void lockSkus(Collection<Long> skuIds) {
        if (skuIds.isEmpty()) {
            return;
        }
        String in = String.join(",", skuIds.stream().map(id -> "?").toList());
        jdbcTemplate.queryForList("select sku_id from product_sku where sku_id in (" + in + ") order by sku_id "
                + lockClause(), Long.class, skuIds.toArray());
    }

    private String lockClause() {
        if (lockClause == null) {
            String product = jdbcTemplate.execute(
                    (ConnectionCallback<String>) c -> c.getMetaData().getDatabaseProductName());
            lockClause = "MySQL".equalsIgnoreCase(product) ? "for share" : "for update";
        }
        return lockClause;
    }
}
