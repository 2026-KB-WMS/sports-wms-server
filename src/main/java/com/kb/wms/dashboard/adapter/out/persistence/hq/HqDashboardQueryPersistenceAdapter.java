package com.kb.wms.dashboard.adapter.out.persistence.hq;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.springframework.stereotype.Component;

import com.kb.wms.dashboard.application.port.in.hq.result.FlowCount;
import com.kb.wms.dashboard.application.port.in.hq.result.InventoryTotals;
import com.kb.wms.dashboard.application.port.in.hq.result.MonthlyFlow;
import com.kb.wms.dashboard.application.port.in.hq.result.PendingCounts;
import com.kb.wms.dashboard.application.port.in.hq.result.TopOutboundSku;
import com.kb.wms.dashboard.application.port.in.hq.result.WarehouseDashboardRow;
import com.kb.wms.dashboard.application.port.in.hq.result.WarehouseFlowQuantity;
import com.kb.wms.dashboard.application.port.out.hq.HqDashboardQueryRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;

/**
 * 대시보드 집계 조회(읽기 전용). 다른 도메인 엔티티를 클래스로 참조하지 않고 JPQL에서 이름과 enum 상수로만
 * 조인한다(ADR-007, ADR-033). 상태 상수는 JPQL 문자열 안의 완전한 이름으로 쓴다.
 */
@Component
public class HqDashboardQueryPersistenceAdapter implements HqDashboardQueryRepository {

    private static final String STORE_ORDER_STATUS = "com.kb.wms.storeorder.domain.enums.StoreOrderStatus.";
    private static final String PURCHASE_ORDER_STATUS = "com.kb.wms.inbound.domain.enums.PurchaseOrderStatus.";
    private static final String INBOUND_STATUS = "com.kb.wms.inbound.domain.enums.InboundStatus.";
    private static final String OUTBOUND_STATUS = "com.kb.wms.outbound.domain.enums.OutboundStatus.";
    private static final String LOT_STATUS = "com.kb.wms.inventory.domain.enums.LotStatus.";
    private static final String PRODUCT_STATUS = "com.kb.wms.product.domain.enums.ProductStatus.";
    private static final String WAREHOUSE_STATUS = "com.kb.wms.warehouse.domain.enums.WarehouseStatus.";

    private static final String OUTBOUND_IN_PROGRESS = OUTBOUND_STATUS + "PICKING, "
            + OUTBOUND_STATUS + "PICKED, " + OUTBOUND_STATUS + "SHIPPED";

    /**
     * 출고 한 항목의 집계 수량. 피킹 완료 전(PICKING)은 shippedQuantity가 아직 0이라 할당 수량을 쓴다.
     * 쿼리는 outbound_line(ol)과 stock_allocation(sa)을 left join한 상태여야 한다.
     */
    private static final String OUTBOUND_QUANTITY = "case when o.status = " + OUTBOUND_STATUS + "PICKING"
            + " then coalesce(sa.allocatedQuantity, 0L) else coalesce(ol.shippedQuantity, 0L) end";

    private static final String OUTBOUND_FROM = """
            from OutboundJpaEntity o
            join StoreOrderJpaEntity so on so.storeOrderId = o.storeOrderId
            left join OutboundLineJpaEntity ol on ol.outboundId = o.outboundId
            left join StockAllocationJpaEntity sa on sa.allocationId = ol.allocationId
            """;

    private static final String INBOUND_FROM = """
            from InboundJpaEntity i
            left join InboundLineJpaEntity il on il.inboundId = i.inboundId
            """;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public PendingCounts findPendingCounts() {
        return new PendingCounts(
                count("select count(so) from StoreOrderJpaEntity so where so.status = "
                        + STORE_ORDER_STATUS + "REQUESTED"),
                count("select count(po) from PurchaseOrderJpaEntity po where po.status = "
                        + PURCHASE_ORDER_STATUS + "REQUESTED"),
                count("select count(so) from StoreOrderJpaEntity so where so.status = "
                        + STORE_ORDER_STATUS + "APPROVED"));
    }

    @Override
    public InventoryTotals findInventoryTotals(LocalDate expiringOnOrBefore) {
        // SKU×창고 합계(ADR-043)에서 읽는다. 로트 상태가 우선이라 한 재고가 두 분류에 겹쳐 잡히지 않고,
        // 불량은 격리·폐기·만료 로트 밖의 품질 불량이므로 총량에서 나머지 분류를 빼서 구한다.
        Object[] sums = entityManager.createQuery("""
                select coalesce(sum(s.totalQuantity), 0L), coalesce(sum(s.soundQuantity), 0L),
                       coalesce(sum(s.quarantinedQuantity), 0L), coalesce(sum(s.disposedQuantity), 0L),
                       coalesce(sum(s.expiredQuantity), 0L)
                from InventorySkuSummaryJpaEntity s
                """, Object[].class).getSingleResult();
        Long totalQuantity = longOf(sums[1]);
        Long quarantinedQuantity = longOf(sums[2]);
        Long disposedQuantity = longOf(sums[3]);
        Long expiredQuantity = longOf(sums[4]);
        Long defectiveQuantity = longOf(sums[0]) - totalQuantity - quarantinedQuantity - disposedQuantity
                - expiredQuantity;
        Long activeSkuCount = count("select count(s) from ProductSkuJpaEntity s where s.status = "
                + PRODUCT_STATUS + "ACTIVE");
        Long expiringLotCount = entityManager.createQuery("""
                select count(l) from LotJpaEntity l
                where l.status = %s
                  and l.expirySortDate <= :limit
                  and exists (select 1 from InventoryLotJpaEntity il
                              where il.lotId = l.lotId and il.onHandQuantity > 0)
                """.formatted(LOT_STATUS + "AVAILABLE"), Long.class)
                .setParameter("limit", expiringOnOrBefore)
                .getSingleResult();
        return new InventoryTotals(totalQuantity, quarantinedQuantity, disposedQuantity, expiredQuantity,
                defectiveQuantity, activeSkuCount, countLowStockSkusAcrossWarehouses(), expiringLotCount);
    }

    @Override
    public FlowCount findInboundCompleted(YearMonth month, Long warehouseId) {
        return completedCount("select coalesce(sum(s.inboundCount), 0L), coalesce(sum(s.receivedQuantity), 0L)"
                + " from InboundMonthlySummaryJpaEntity s where s.monthStart = :month"
                + warehouseFilter("s.warehouseId", warehouseId), month, warehouseId);
    }

    @Override
    public FlowCount findInboundInProgress(Long warehouseId) {
        String jpql = "select count(distinct i.inboundId), coalesce(sum(il.receivedQuantity), 0L) " + INBOUND_FROM
                + "where i.status = " + INBOUND_STATUS + "INSPECTING" + warehouseFilter("i.warehouseId", warehouseId);
        return flowCount(jpql, warehouseId);
    }

    @Override
    public FlowCount findOutboundCompleted(YearMonth month, Long warehouseId) {
        return completedCount("select coalesce(sum(s.outboundCount), 0L), coalesce(sum(s.shippedQuantity), 0L)"
                + " from OutboundMonthlySummaryJpaEntity s where s.monthStart = :month"
                + warehouseFilter("s.warehouseId", warehouseId), month, warehouseId);
    }

    @Override
    public Map<Long, FlowCount> findOutboundInProgressByWarehouse(Long warehouseId) {
        TypedQuery<Object[]> query = entityManager.createQuery("select so.warehouseId, count(distinct o.outboundId), coalesce(sum("
                + OUTBOUND_QUANTITY + "), 0L) " + OUTBOUND_FROM + "where o.status in (" + OUTBOUND_IN_PROGRESS + ")"
                + warehouseFilter("so.warehouseId", warehouseId) + " group by so.warehouseId", Object[].class);
        bindWarehouse(query, warehouseId);
        Map<Long, FlowCount> byWarehouse = new HashMap<>();
        for (Object[] row : query.getResultList()) {
            byWarehouse.put(longOf(row[0]), new FlowCount(longOf(row[1]), longOf(row[2])));
        }
        return byWarehouse;
    }

    @Override
    public Map<String, Long> countStoreOrdersByStatus(YearMonth month) {
        List<Object[]> rows = entityManager.createQuery("""
                select so.status, count(so) from StoreOrderJpaEntity so
                where so.requestedAt >= :from and so.requestedAt < :to
                group by so.status
                """, Object[].class)
                .setParameter("from", start(month))
                .setParameter("to", end(month))
                .getResultList();
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (Object[] row : rows) {
            byStatus.put(((Enum<?>) row[0]).name(), longOf(row[1]));
        }
        return byStatus;
    }

    @Override
    public List<WarehouseDashboardRow> findWarehouseRows(YearMonth month, Map<Long, FlowCount> outboundInProgress) {
        List<Object[]> warehouses = entityManager.createQuery(
                "select w.warehouseId, w.name from WarehouseJpaEntity w where w.status = "
                        + WAREHOUSE_STATUS + "ACTIVE order by w.warehouseId", Object[].class)
                .getResultList();

        Map<Long, Long> inventoryByWarehouse = new HashMap<>();
        for (Object[] row : entityManager.createQuery("""
                select s.warehouseId, coalesce(sum(s.soundQuantity), 0L)
                from InventorySkuSummaryJpaEntity s
                group by s.warehouseId
                """, Object[].class).getResultList()) {
            inventoryByWarehouse.put(longOf(row[0]), longOf(row[1]));
        }

        Map<Long, Long> inboundCompleted = sumByWarehouse("select s.warehouseId, s.receivedQuantity"
                + " from InboundMonthlySummaryJpaEntity s where s.monthStart = :month", month);
        Map<Long, Long> inboundInProgress = sumByWarehouse("select i.warehouseId, coalesce(sum(il.receivedQuantity), 0L) "
                + INBOUND_FROM + "where i.status = " + INBOUND_STATUS + "INSPECTING group by i.warehouseId", null);
        Map<Long, Long> outboundCompleted = sumByWarehouse("select s.warehouseId, s.shippedQuantity"
                + " from OutboundMonthlySummaryJpaEntity s where s.monthStart = :month", month);

        Map<Long, Long> lowStockByWarehouse = countLowStockSkusByWarehouse();
        List<WarehouseDashboardRow> result = new ArrayList<>();
        for (Object[] row : warehouses) {
            Long warehouseId = longOf(row[0]);
            result.add(new WarehouseDashboardRow(warehouseId, (String) row[1],
                    inventoryByWarehouse.getOrDefault(warehouseId, 0L),
                    lowStockByWarehouse.getOrDefault(warehouseId, 0L),
                    new WarehouseFlowQuantity(inboundCompleted.getOrDefault(warehouseId, 0L),
                            inboundInProgress.getOrDefault(warehouseId, 0L)),
                    new WarehouseFlowQuantity(outboundCompleted.getOrDefault(warehouseId, 0L),
                            outboundInProgress.getOrDefault(warehouseId, new FlowCount(0L, 0L)).quantity())));
        }
        return result;
    }

    @Override
    public List<MonthlyFlow> findMonthlyCompleted(YearMonth from, YearMonth to, Long warehouseId) {
        Map<YearMonth, long[]> byMonth = new TreeMap<>();
        accumulateMonthly(byMonth, 0, "select s.monthStart, sum(s.receivedQuantity) from InboundMonthlySummaryJpaEntity s"
                + " where s.monthStart >= :from and s.monthStart <= :to" + warehouseFilter("s.warehouseId", warehouseId)
                + " group by s.monthStart", from, to, warehouseId);
        accumulateMonthly(byMonth, 1, "select s.monthStart, sum(s.shippedQuantity) from OutboundMonthlySummaryJpaEntity s"
                + " where s.monthStart >= :from and s.monthStart <= :to" + warehouseFilter("s.warehouseId", warehouseId)
                + " group by s.monthStart", from, to, warehouseId);
        List<MonthlyFlow> result = new ArrayList<>();
        byMonth.forEach((month, quantities) ->
                result.add(new MonthlyFlow(month, quantities[0], quantities[1], null, null)));
        return result;
    }

    @Override
    public List<TopOutboundSku> findTopOutboundSkus(YearMonth month, Long warehouseId, int limit) {
        // 항목의 SKU(ADR-044)로 상위만 먼저 고르고, SKU 코드·이름은 고른 SKU만 읽는다. 발주는 창고 조건이 있을 때만 조인한다.
        String jpql = "select ol.skuId, sum(ol.shippedQuantity) from OutboundJpaEntity o"
                + " join OutboundLineJpaEntity ol on ol.outboundId = o.outboundId"
                + (warehouseId == null ? "" : " join StoreOrderJpaEntity so on so.storeOrderId = o.storeOrderId")
                + " where o.status = " + OUTBOUND_STATUS + "DELIVERED"
                + " and o.deliveredAt >= :from and o.deliveredAt < :to"
                + warehouseFilter("so.warehouseId", warehouseId)
                + " group by ol.skuId order by sum(ol.shippedQuantity) desc, ol.skuId asc";
        TypedQuery<Object[]> query = entityManager.createQuery(jpql, Object[].class)
                .setParameter("from", start(month))
                .setParameter("to", end(month))
                .setMaxResults(limit);
        bindWarehouse(query, warehouseId);
        List<Object[]> rows = query.getResultList();
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, Object[]> skus = new HashMap<>();
        entityManager.createQuery("select s.skuId, s.skuCode, s.name from ProductSkuJpaEntity s where s.skuId in :skuIds",
                        Object[].class)
                .setParameter("skuIds", rows.stream().map(row -> longOf(row[0])).toList())
                .getResultList()
                .forEach(sku -> skus.put(longOf(sku[0]), sku));
        List<TopOutboundSku> result = new ArrayList<>();
        for (Object[] row : rows) {
            Object[] sku = skus.get(longOf(row[0]));
            result.add(new TopOutboundSku(longOf(row[0]), (String) sku[1], (String) sku[2], longOf(row[1])));
        }
        return result;
    }

    // ---------- 내부 헬퍼 ----------

    private Long count(String jpql) {
        return longOf(entityManager.createQuery(jpql, Long.class).getSingleResult());
    }

    private FlowCount flowCount(String jpql, Long warehouseId) {
        TypedQuery<Object[]> query = entityManager.createQuery(jpql, Object[].class);
        bindWarehouse(query, warehouseId);
        Object[] row = query.getSingleResult();
        return new FlowCount(longOf(row[0]), longOf(row[1]));
    }

    /**
     * 월×창고 합계(ADR-042)에서 완료 건수·수량을 읽는다. 쿼리는 (건수 합, 수량 합)을 돌려줘야 한다.
     * 완료 건은 완료 시각이 속한 달의 행에 더해져 있으므로 월 범위 조건이 필요 없다.
     */
    private FlowCount completedCount(String jpql, YearMonth month, Long warehouseId) {
        TypedQuery<Object[]> query = entityManager.createQuery(jpql, Object[].class)
                .setParameter("month", month.atDay(1));
        bindWarehouse(query, warehouseId);
        Object[] row = query.getSingleResult();
        return new FlowCount(longOf(row[0]), longOf(row[1]));
    }

    /** 창고별 수량. 쿼리는 (창고 ID, 수량)을 돌려줘야 하고, {@code month}가 있으면 :month에 그 달 1일을 건다. */
    private Map<Long, Long> sumByWarehouse(String jpql, YearMonth month) {
        TypedQuery<Object[]> query = entityManager.createQuery(jpql, Object[].class);
        if (month != null) {
            query.setParameter("month", month.atDay(1));
        }
        Map<Long, Long> byWarehouse = new HashMap<>();
        for (Object[] row : query.getResultList()) {
            byWarehouse.merge(longOf(row[0]), longOf(row[1]), Long::sum);
        }
        return byWarehouse;
    }

    /** 월별 수량을 {@code index} 자리에 쌓는다. 쿼리는 (그 달 1일, 수량)을 돌려줘야 한다. */
    private void accumulateMonthly(Map<YearMonth, long[]> byMonth, int index, String jpql,
                                   YearMonth from, YearMonth to, Long warehouseId) {
        TypedQuery<Object[]> query = entityManager.createQuery(jpql, Object[].class)
                .setParameter("from", from.atDay(1))
                .setParameter("to", to.atDay(1));
        bindWarehouse(query, warehouseId);
        for (Object[] row : query.getResultList()) {
            byMonth.computeIfAbsent(YearMonth.from((LocalDate) row[0]), k -> new long[2])[index] += longOf(row[1]);
        }
    }

    /**
     * 전 창고 합산 가용 재고가 안전 재고 미만인 SKU 수. 재고 부족 테이블(ADR-040)만 읽는다.
     * 가용은 음수가 아니므로 합산이 안전 재고 미만이면 모든 창고에서도 미만이다. 그래서 대상은 모든 창고에 부족 행이 있는
     * SKU뿐이고, 그중 부족 행의 가용 합이 안전 재고 미만인 것만 센다. 부족 테이블은 상태와 무관하게 모든 창고를 대상으로
     * 만들어지므로 창고 수도 상태 없이 센다.
     */
    private Long countLowStockSkusAcrossWarehouses() {
        return count("""
                select count(low.skuId) from (
                    select ls.skuId as skuId from InventoryLowStockJpaEntity ls
                    join ProductSkuJpaEntity s on s.skuId = ls.skuId
                    group by ls.skuId, s.safetyStockQuantity
                    having count(ls) = (select count(w) from WarehouseJpaEntity w)
                       and sum(ls.availableQuantity) < s.safetyStockQuantity
                ) low
                """);
    }

    /** 창고별로 가용 재고가 안전 재고 미만인 SKU 수(창고 필터를 준 low-stock 조회와 같다). */
    private Map<Long, Long> countLowStockSkusByWarehouse() {
        Map<Long, Long> byWarehouse = new HashMap<>();
        for (Object[] row : entityManager.createQuery(
                "select ls.warehouseId, count(ls) from InventoryLowStockJpaEntity ls group by ls.warehouseId",
                Object[].class).getResultList()) {
            byWarehouse.put(longOf(row[0]), longOf(row[1]));
        }
        return byWarehouse;
    }

    private static String warehouseFilter(String column, Long warehouseId) {
        return warehouseId == null ? "" : " and " + column + " = :warehouseId";
    }

    private static void bindWarehouse(TypedQuery<?> query, Long warehouseId) {
        if (warehouseId != null) {
            query.setParameter("warehouseId", warehouseId);
        }
    }

    private static LocalDateTime start(YearMonth month) {
        return month.atDay(1).atStartOfDay();
    }

    /** 해당 월의 다음 달 1일 0시. 월 범위는 {@code >= start, < end}로 건다. */
    private static LocalDateTime end(YearMonth month) {
        return month.plusMonths(1).atDay(1).atStartOfDay();
    }

    private static Long longOf(Object value) {
        return value == null ? 0L : ((Number) value).longValue();
    }
}
