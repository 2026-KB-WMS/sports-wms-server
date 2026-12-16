package com.kb.wms.outbound.adapter.out.persistence.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.kb.wms.outbound.adapter.out.persistence.entity.OutboundJpaEntity;
import com.kb.wms.outbound.application.port.in.result.OutboundLineView;
import com.kb.wms.outbound.application.port.in.result.OutboundSummary;
import com.kb.wms.outbound.application.port.in.result.OutboundView;

/** 출고 조회 전용. 다른 도메인 테이블은 ID 기준 읽기 전용 조인만 한다(ADR-007). */
public interface OutboundQueryJpaRepository extends Repository<OutboundJpaEntity, Long> {

    /** 목록 2단계: 뽑아 둔 출고 ID의 항목만 집계한다. 순서는 호출한 쪽이 ID 순서대로 맞춘다(커서 페이징, #411). */
    @Query("""
            select new com.kb.wms.outbound.application.port.in.result.OutboundSummary(
                ob.outboundId, ob.outboundNo, o.storeOrderId, o.orderNo, o.storeId, st.name,
                o.warehouseId, w.name, ob.status, count(l), ob.shippedAt, ob.shippedBy, su.name, ob.createdAt)
            from OutboundJpaEntity ob
            join StoreOrderJpaEntity o on o.storeOrderId = ob.storeOrderId
            join StoreJpaEntity st on st.storeId = o.storeId
            left join WarehouseJpaEntity w on w.warehouseId = o.warehouseId
            left join UserJpaEntity su on su.userId = ob.shippedBy
            join OutboundLineJpaEntity l on l.outboundId = ob.outboundId
            where ob.outboundId in :ids
            group by ob.outboundId, ob.outboundNo, o.storeOrderId, o.orderNo, o.storeId, st.name,
                     o.warehouseId, w.name, ob.status, ob.shippedAt, ob.shippedBy, su.name, ob.createdAt
            """)
    List<OutboundSummary> summariesByIds(@Param("ids") Collection<Long> ids);

    @Query("""
            select new com.kb.wms.outbound.application.port.in.result.OutboundView(
                ob.outboundId, ob.outboundNo, ob.status, o.storeOrderId, o.orderNo, o.storeId, st.name,
                o.warehouseId, w.name, ob.shippedAt, ob.shippedBy, su.name, ob.deliveredAt, ob.note,
                ob.createdAt, ob.updatedAt)
            from OutboundJpaEntity ob
            join StoreOrderJpaEntity o on o.storeOrderId = ob.storeOrderId
            join StoreJpaEntity st on st.storeId = o.storeId
            left join WarehouseJpaEntity w on w.warehouseId = o.warehouseId
            left join UserJpaEntity su on su.userId = ob.shippedBy
            where ob.outboundId = :outboundId
            """)
    Optional<OutboundView> findView(@Param("outboundId") Long outboundId);

    @Query("""
            select new com.kb.wms.outbound.application.port.in.result.OutboundLineView(
                l.outboundLineId, a.allocationId, a.storeOrderLineId, k.skuId, k.skuCode, k.name, k.unit,
                a.inventoryLotId, lot.lotId, lot.lotNumber, lot.expiryDate, sec.sectionId, sec.sectionCode,
                a.allocatedQuantity, l.shippedQuantity, l.confirmedUnitSupplyPrice)
            from OutboundLineJpaEntity l
            join StockAllocationJpaEntity a on a.allocationId = l.allocationId
            join StoreOrderLineJpaEntity sl on sl.storeOrderLineId = a.storeOrderLineId
            join ProductSkuJpaEntity k on k.skuId = sl.skuId
            join InventoryLotJpaEntity il on il.inventoryLotId = a.inventoryLotId
            join LotJpaEntity lot on lot.lotId = il.lotId
            join WarehouseSectionJpaEntity sec on sec.sectionId = il.sectionId
            where l.outboundId = :outboundId
            order by l.outboundLineId asc
            """)
    List<OutboundLineView> findLineViews(@Param("outboundId") Long outboundId);
}
