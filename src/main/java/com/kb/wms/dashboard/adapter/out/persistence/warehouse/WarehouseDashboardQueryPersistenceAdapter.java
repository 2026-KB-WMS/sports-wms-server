package com.kb.wms.dashboard.adapter.out.persistence.warehouse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.kb.wms.dashboard.application.port.in.warehouse.result.CapacityUsage;
import com.kb.wms.dashboard.application.port.in.warehouse.result.InboundWorkCounts;
import com.kb.wms.dashboard.application.port.in.warehouse.result.LowStockSku;
import com.kb.wms.dashboard.application.port.in.warehouse.result.OutboundWorkCounts;
import com.kb.wms.dashboard.application.port.in.warehouse.result.WarehouseInventoryAlerts;
import com.kb.wms.dashboard.application.port.out.warehouse.WarehouseDashboardQueryRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * 창고 관리자 홈 집계 조회(읽기 전용). 다른 도메인 엔티티를 클래스로 참조하지 않고 JPQL에서 이름과 enum 상수로만
 * 조인한다(ADR-007, ADR-033). 상태 상수는 JPQL 문자열 안의 완전한 이름으로 쓴다.
 */
@Component
public class WarehouseDashboardQueryPersistenceAdapter implements WarehouseDashboardQueryRepository {

    private static final String INBOUND_STATUS = "com.kb.wms.inbound.domain.enums.InboundStatus.";
    private static final String OUTBOUND_STATUS = "com.kb.wms.outbound.domain.enums.OutboundStatus.";
    private static final String LOT_STATUS = "com.kb.wms.inventory.domain.enums.LotStatus.";
    private static final String WAREHOUSE_STATUS = "com.kb.wms.warehouse.domain.enums.WarehouseStatus.";

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public InboundWorkCounts findInboundWorkCounts(Long warehouseId) {
        Map<String, Long> byStatus = countByStatus("""
                select i.status, count(i) from InboundJpaEntity i
                where i.warehouseId = :warehouseId and i.status in (%s, %s)
                group by i.status
                """.formatted(INBOUND_STATUS + "ARRIVED", INBOUND_STATUS + "INSPECTING"), warehouseId);
        return new InboundWorkCounts(byStatus.getOrDefault("ARRIVED", 0L), byStatus.getOrDefault("INSPECTING", 0L));
    }

    @Override
    public OutboundWorkCounts findOutboundWorkCounts(Long warehouseId) {
        // 출고에는 창고 컬럼이 없어 지점 발주의 담당 창고로 거른다.
        Map<String, Long> byStatus = countByStatus("""
                select o.status, count(o) from OutboundJpaEntity o
                join StoreOrderJpaEntity so on so.storeOrderId = o.storeOrderId
                where so.warehouseId = :warehouseId and o.status in (%s, %s, %s, %s)
                group by o.status
                """.formatted(OUTBOUND_STATUS + "READY", OUTBOUND_STATUS + "PICKING", OUTBOUND_STATUS + "PICKED",
                OUTBOUND_STATUS + "SHIPPED"), warehouseId);
        return new OutboundWorkCounts(
                byStatus.getOrDefault("READY", 0L),
                byStatus.getOrDefault("PICKING", 0L) + byStatus.getOrDefault("PICKED", 0L),
                byStatus.getOrDefault("SHIPPED", 0L));
    }

    @Override
    public CapacityUsage findCapacityUsage(Long warehouseId) {
        BigDecimal capacity = entityManager.createQuery("""
                select coalesce(sum(ws.capacity), 0) from WarehouseSectionJpaEntity ws
                where ws.warehouseId = :warehouseId and ws.parentSectionId is null and ws.status = %s
                """.formatted(WAREHOUSE_STATUS + "ACTIVE"), BigDecimal.class)
                .setParameter("warehouseId", warehouseId)
                .getSingleResult();
        BigDecimal currentCapacity = entityManager.createQuery("""
                select coalesce(sum(ws.currentCapacity), 0) from WarehouseSectionJpaEntity ws
                where ws.warehouseId = :warehouseId and ws.status = %s
                """.formatted(WAREHOUSE_STATUS + "ACTIVE"), BigDecimal.class)
                .setParameter("warehouseId", warehouseId)
                .getSingleResult();
        return CapacityUsage.of(capacity, currentCapacity);
    }

    @Override
    public WarehouseInventoryAlerts findInventoryAlerts(Long warehouseId, LocalDate expiringOnOrBefore,
                                                        int lowStockLimit) {
        Long lowStockCount = entityManager.createQuery(
                "select count(ls) from InventoryLowStockJpaEntity ls where ls.warehouseId = :warehouseId", Long.class)
                .setParameter("warehouseId", warehouseId)
                .getSingleResult();
        Long expiringLotCount = entityManager.createQuery("""
                select count(l) from LotJpaEntity l
                where l.status = %s
                  and l.expiryDate is not null and l.expiryDate <= :limit
                  and exists (select 1 from InventoryLotJpaEntity il
                              join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
                              where il.lotId = l.lotId and il.onHandQuantity > 0 and ws.warehouseId = :warehouseId)
                """.formatted(LOT_STATUS + "AVAILABLE"), Long.class)
                .setParameter("limit", expiringOnOrBefore)
                .setParameter("warehouseId", warehouseId)
                .getSingleResult();
        return new WarehouseInventoryAlerts(lowStockCount, findLowStockSkus(warehouseId, lowStockLimit),
                expiringLotCount);
    }

    /**
     * 이 창고에서 가용 재고가 안전 재고 미만인 SKU를 부족 폭이 큰 순서로 {@code limit}개 돌려준다(같으면 SKU ID 오름차순).
     * 재고 부족 테이블(ADR-040)을 읽으므로 GET /inventory/low-stock과 조건이 같고, 재고가 없는 SKU도 가용 0으로 들어 있다.
     */
    private List<LowStockSku> findLowStockSkus(Long warehouseId, int limit) {
        List<LowStockSku> lowStock = new ArrayList<>();
        for (Object[] row : entityManager.createQuery("""
                select ls.skuId, s.skuCode, s.name, ls.availableQuantity, s.safetyStockQuantity
                from InventoryLowStockJpaEntity ls
                join ProductSkuJpaEntity s on s.skuId = ls.skuId
                where ls.warehouseId = :warehouseId
                order by ls.shortageQuantity desc, ls.skuId asc
                """, Object[].class)
                .setParameter("warehouseId", warehouseId)
                .setMaxResults(limit)
                .getResultList()) {
            lowStock.add(new LowStockSku(longOf(row[0]), (String) row[1], (String) row[2], longOf(row[3]),
                    longOf(row[4])));
        }
        return lowStock;
    }

    private Map<String, Long> countByStatus(String jpql, Long warehouseId) {
        Map<String, Long> byStatus = new HashMap<>();
        for (Object[] row : entityManager.createQuery(jpql, Object[].class)
                .setParameter("warehouseId", warehouseId)
                .getResultList()) {
            byStatus.put(((Enum<?>) row[0]).name(), longOf(row[1]));
        }
        return byStatus;
    }

    private static Long longOf(Object value) {
        return value == null ? 0L : ((Number) value).longValue();
    }
}
