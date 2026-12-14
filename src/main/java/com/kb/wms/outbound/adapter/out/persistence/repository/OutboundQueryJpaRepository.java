package com.kb.wms.outbound.adapter.out.persistence.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.kb.wms.outbound.adapter.out.persistence.entity.OutboundJpaEntity;
import com.kb.wms.outbound.application.port.in.result.OutboundLineView;
import com.kb.wms.outbound.application.port.in.result.OutboundSummary;
import com.kb.wms.outbound.application.port.in.result.OutboundView;
import com.kb.wms.outbound.domain.enums.OutboundStatus;

/** 출고 조회 전용. 다른 도메인 테이블은 ID 기준 읽기 전용 조인만 한다(ADR-007). */
public interface OutboundQueryJpaRepository extends Repository<OutboundJpaEntity, Long> {

    /**
     * 출고에는 항목이 1개 이상이므로 항목과 inner join해 항목 수를 센다. 창고는 발주에 배정된 창고다.
     * 정렬·페이징은 {@code Pageable}이 정하고, {@code group by} 쿼리라 건수 쿼리를 따로 둔다.
     */
    @Query(value = """
            select new com.kb.wms.outbound.application.port.in.result.OutboundSummary(
                ob.outboundId, ob.outboundNo, o.storeOrderId, o.orderNo, o.storeId, st.name,
                o.warehouseId, w.name, ob.status, count(l), ob.shippedAt, ob.shippedBy, su.name, ob.createdAt)
            from OutboundJpaEntity ob
            join StoreOrderJpaEntity o on o.storeOrderId = ob.storeOrderId
            join StoreJpaEntity st on st.storeId = o.storeId
            left join WarehouseJpaEntity w on w.warehouseId = o.warehouseId
            left join UserJpaEntity su on su.userId = ob.shippedBy
            join OutboundLineJpaEntity l on l.outboundId = ob.outboundId
            where (:status is null or ob.status = :status)
              and (:warehouseId is null or o.warehouseId = :warehouseId)
              and (:scoped = false or o.warehouseId in :warehouseIds)
              and (:storeId is null or o.storeId = :storeId)
              and (:storeOrderId is null or o.storeOrderId = :storeOrderId)
              and (:keyword is null
                   or lower(ob.outboundNo) like lower(concat('%', :keyword, '%'))
                   or lower(o.orderNo) like lower(concat('%', :keyword, '%')))
              and (:createdFrom is null or ob.createdAt >= :createdFrom)
              and (:createdTo is null or ob.createdAt <= :createdTo)
            group by ob.outboundId, ob.outboundNo, o.storeOrderId, o.orderNo, o.storeId, st.name,
                     o.warehouseId, w.name, ob.status, ob.shippedAt, ob.shippedBy, su.name, ob.createdAt
            """,
            countQuery = """
            select count(distinct ob.outboundId)
            from OutboundJpaEntity ob
            join StoreOrderJpaEntity o on o.storeOrderId = ob.storeOrderId
            join StoreJpaEntity st on st.storeId = o.storeId
            left join WarehouseJpaEntity w on w.warehouseId = o.warehouseId
            join OutboundLineJpaEntity l on l.outboundId = ob.outboundId
            where (:status is null or ob.status = :status)
              and (:warehouseId is null or o.warehouseId = :warehouseId)
              and (:scoped = false or o.warehouseId in :warehouseIds)
              and (:storeId is null or o.storeId = :storeId)
              and (:storeOrderId is null or o.storeOrderId = :storeOrderId)
              and (:keyword is null
                   or lower(ob.outboundNo) like lower(concat('%', :keyword, '%'))
                   or lower(o.orderNo) like lower(concat('%', :keyword, '%')))
              and (:createdFrom is null or ob.createdAt >= :createdFrom)
              and (:createdTo is null or ob.createdAt <= :createdTo)
            """)
    Page<OutboundSummary> search(@Param("status") OutboundStatus status,
                                 @Param("warehouseId") Long warehouseId,
                                 @Param("storeId") Long storeId,
                                 @Param("storeOrderId") Long storeOrderId,
                                 @Param("keyword") String keyword,
                                 @Param("createdFrom") LocalDateTime createdFrom,
                                 @Param("createdTo") LocalDateTime createdTo,
                                 @Param("scoped") boolean scoped,
                                 @Param("warehouseIds") Collection<Long> warehouseIds,
                                 Pageable pageable);

    /**
     * 목록 1단계: 출고 ID만 뽑는다. 항목 집계·지점명 없이 출고와 발주만 읽어 정렬·LIMIT을 끝낸다
     * (출고는 항목이 1개 이상이고 지점·발주는 항상 있어 조인이 행을 줄이지 않는다). 정렬은 {@code ob.*}일 때만 쓴다.
     */
    @Query("""
            select ob.outboundId
            from OutboundJpaEntity ob
            join StoreOrderJpaEntity o on o.storeOrderId = ob.storeOrderId
            where (:status is null or ob.status = :status)
              and (:warehouseId is null or o.warehouseId = :warehouseId)
              and (:scoped = false or o.warehouseId in :warehouseIds)
              and (:storeId is null or o.storeId = :storeId)
              and (:storeOrderId is null or o.storeOrderId = :storeOrderId)
              and (:keyword is null
                   or lower(ob.outboundNo) like lower(concat('%', :keyword, '%'))
                   or lower(o.orderNo) like lower(concat('%', :keyword, '%')))
              and (:createdFrom is null or ob.createdAt >= :createdFrom)
              and (:createdTo is null or ob.createdAt <= :createdTo)
            """)
    Page<Long> searchIds(@Param("status") OutboundStatus status,
                         @Param("warehouseId") Long warehouseId,
                         @Param("storeId") Long storeId,
                         @Param("storeOrderId") Long storeOrderId,
                         @Param("keyword") String keyword,
                         @Param("createdFrom") LocalDateTime createdFrom,
                         @Param("createdTo") LocalDateTime createdTo,
                         @Param("scoped") boolean scoped,
                         @Param("warehouseIds") Collection<Long> warehouseIds,
                         Pageable pageable);

    /** 목록 2단계: 뽑아 둔 출고 ID의 항목만 집계한다. 순서는 호출한 쪽이 ID 순서대로 맞춘다. */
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
