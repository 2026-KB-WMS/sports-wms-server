package com.kb.wms.inbound.adapter.out.persistence.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

import com.kb.wms.inbound.adapter.out.persistence.entity.PurchaseOrderJpaEntity;
import com.kb.wms.inbound.application.port.in.result.PurchaseOrderSummary;
import com.kb.wms.inbound.application.port.in.result.PurchaseOrderView;

public interface PurchaseOrderJpaRepository extends JpaRepository<PurchaseOrderJpaEntity, Long> {

    boolean existsByPurchaseOrderNo(String purchaseOrderNo);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select po from PurchaseOrderJpaEntity po where po.purchaseOrderId = :purchaseOrderId")
    Optional<PurchaseOrderJpaEntity> findByIdForUpdate(@Param("purchaseOrderId") Long purchaseOrderId);

    /**
     * 발주는 항목이 1개 이상이므로 항목과 inner join해 항목 수·금액 합계를 집계한다.
     * 공급처는 항목에 배정되므로 공급처 필터는 항목의 공급처로 판단한다.
     */
    /** 목록 2단계: 뽑아 둔 발주 ID의 항목만 집계한다. 순서는 호출한 쪽이 ID 순서대로 맞춘다(#423). */
    @Query("""
            select new com.kb.wms.inbound.application.port.in.result.PurchaseOrderSummary(
                po.purchaseOrderId, po.purchaseOrderNo, po.warehouseId, w.name,
                po.status, po.expectedAt, count(l), sum(l.lineAmount), po.createdBy, cu.name, po.createdAt)
            from PurchaseOrderJpaEntity po
            join WarehouseJpaEntity w on w.warehouseId = po.warehouseId
            join PurchaseOrderLineJpaEntity l on l.purchaseOrderId = po.purchaseOrderId
            left join UserJpaEntity cu on cu.userId = po.createdBy
            where po.purchaseOrderId in :ids
            group by po.purchaseOrderId, po.purchaseOrderNo, po.warehouseId, w.name,
                     po.status, po.expectedAt, po.createdBy, cu.name, po.createdAt
            """)
    List<PurchaseOrderSummary> summariesByIds(@Param("ids") Collection<Long> ids);

    @Query("""
            select new com.kb.wms.inbound.application.port.in.result.PurchaseOrderView(
                po.purchaseOrderId, po.purchaseOrderNo, po.warehouseId, w.name,
                po.status, po.expectedAt, po.note, count(l), sum(l.lineAmount), po.createdBy, cu.name,
                po.createdAt, po.updatedAt)
            from PurchaseOrderJpaEntity po
            join WarehouseJpaEntity w on w.warehouseId = po.warehouseId
            join PurchaseOrderLineJpaEntity l on l.purchaseOrderId = po.purchaseOrderId
            left join UserJpaEntity cu on cu.userId = po.createdBy
            where po.purchaseOrderId = :purchaseOrderId
            group by po.purchaseOrderId, po.purchaseOrderNo, po.warehouseId, w.name,
                     po.status, po.expectedAt, po.note, po.createdBy, cu.name, po.createdAt, po.updatedAt
            """)
    Optional<PurchaseOrderView> findView(@Param("purchaseOrderId") Long purchaseOrderId);
}
