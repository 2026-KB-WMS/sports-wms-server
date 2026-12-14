package com.kb.wms.inventory.adapter.out.persistence.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.kb.wms.inventory.adapter.out.persistence.entity.InventoryTransactionJpaEntity;
import com.kb.wms.inventory.application.port.in.result.InventoryTransactionView;
import com.kb.wms.inventory.domain.enums.ReferenceType;
import com.kb.wms.inventory.domain.enums.TransactionType;

public interface InventoryTransactionJpaRepository extends JpaRepository<InventoryTransactionJpaEntity, Long> {

    @Query(value = """
            select new com.kb.wms.inventory.application.port.in.result.InventoryTransactionView(
                t.transactionId, t.inventoryLotId, ws.warehouseId, ws.sectionId, ws.sectionCode,
                s.skuId, s.skuCode, l.lotId, l.lotNumber,
                t.transactionType, t.quantityDelta, t.beforeQuantity, t.afterQuantity,
                t.referenceType, t.referenceId, t.reason, t.createdBy, cu.name, t.createdAt)
            from InventoryTransactionJpaEntity t
            join InventoryLotJpaEntity il on il.inventoryLotId = t.inventoryLotId
            join LotJpaEntity l on l.lotId = il.lotId
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            left join UserJpaEntity cu on cu.userId = t.createdBy
            where (:inventoryLotId is null or t.inventoryLotId = :inventoryLotId)
              and (:warehouseId is null or ws.warehouseId = :warehouseId)
              and (:scoped = false or ws.warehouseId in :warehouseIds)
              and (:sectionId is null or il.sectionId = :sectionId)
              and (:skuId is null or s.skuId = :skuId)
              and (:lotId is null or il.lotId = :lotId)
              and (:transactionType is null or t.transactionType = :transactionType)
              and (:referenceType is null or t.referenceType = :referenceType)
              and (:referenceId is null or t.referenceId = :referenceId)
              and (:createdFrom is null or t.createdAt >= :createdFrom)
              and (:createdTo is null or t.createdAt <= :createdTo)
            """,
            countQuery = """
            select count(t)
            from InventoryTransactionJpaEntity t
            join InventoryLotJpaEntity il on il.inventoryLotId = t.inventoryLotId
            join LotJpaEntity l on l.lotId = il.lotId
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            where (:inventoryLotId is null or t.inventoryLotId = :inventoryLotId)
              and (:warehouseId is null or ws.warehouseId = :warehouseId)
              and (:scoped = false or ws.warehouseId in :warehouseIds)
              and (:sectionId is null or il.sectionId = :sectionId)
              and (:skuId is null or s.skuId = :skuId)
              and (:lotId is null or il.lotId = :lotId)
              and (:transactionType is null or t.transactionType = :transactionType)
              and (:referenceType is null or t.referenceType = :referenceType)
              and (:referenceId is null or t.referenceId = :referenceId)
              and (:createdFrom is null or t.createdAt >= :createdFrom)
              and (:createdTo is null or t.createdAt <= :createdTo)
            """)
    Page<InventoryTransactionView> findViews(@Param("inventoryLotId") Long inventoryLotId,
                                             @Param("warehouseId") Long warehouseId,
                                             @Param("scoped") boolean scoped,
                                             @Param("warehouseIds") Collection<Long> warehouseIds,
                                             @Param("sectionId") Long sectionId,
                                             @Param("skuId") Long skuId,
                                             @Param("lotId") Long lotId,
                                             @Param("transactionType") TransactionType transactionType,
                                             @Param("referenceType") ReferenceType referenceType,
                                             @Param("referenceId") Long referenceId,
                                             @Param("createdFrom") LocalDateTime createdFrom,
                                             @Param("createdTo") LocalDateTime createdTo,
            Pageable pageable);

    /**
     * 이력 ID만 먼저 뽑는 1단계 쿼리. 거래 테이블만 읽어 {@code created_at} 인덱스로 정렬·LIMIT을 끝낸다.
     * 구역·창고·SKU·로트 조건은 재고 로트 서브쿼리로 거른다(거래는 항상 로트가 있어 조인 결과가 줄지 않는다).
     * 정렬은 거래 컬럼({@code t.*})일 때만 쓴다. 다른 테이블 컬럼 정렬은 {@link #findViews}를 쓴다.
     */
    @Query("""
            select t.transactionId
            from InventoryTransactionJpaEntity t
            where (:inventoryLotId is null or t.inventoryLotId = :inventoryLotId)
              and (:transactionType is null or t.transactionType = :transactionType)
              and (:referenceType is null or t.referenceType = :referenceType)
              and (:referenceId is null or t.referenceId = :referenceId)
              and (:createdFrom is null or t.createdAt >= :createdFrom)
              and (:createdTo is null or t.createdAt <= :createdTo)
              and (:lotFiltered = false or t.inventoryLotId in (
                    select il.inventoryLotId
                    from InventoryLotJpaEntity il
                    join LotJpaEntity l on l.lotId = il.lotId
                    join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
                    where (:warehouseId is null or ws.warehouseId = :warehouseId)
                      and (:scoped = false or ws.warehouseId in :warehouseIds)
                      and (:sectionId is null or il.sectionId = :sectionId)
                      and (:skuId is null or l.skuId = :skuId)
                      and (:lotId is null or il.lotId = :lotId)))
            """)
    Page<Long> findIds(@Param("inventoryLotId") Long inventoryLotId,
                       @Param("lotFiltered") boolean lotFiltered,
                       @Param("warehouseId") Long warehouseId,
                       @Param("scoped") boolean scoped,
                       @Param("warehouseIds") Collection<Long> warehouseIds,
                       @Param("sectionId") Long sectionId,
                       @Param("skuId") Long skuId,
                       @Param("lotId") Long lotId,
                       @Param("transactionType") TransactionType transactionType,
                       @Param("referenceType") ReferenceType referenceType,
                       @Param("referenceId") Long referenceId,
                       @Param("createdFrom") LocalDateTime createdFrom,
                       @Param("createdTo") LocalDateTime createdTo,
                       Pageable pageable);

    /** 2단계: 뽑아 둔 ID의 화면용 행만 조인해 읽는다. 순서는 호출한 쪽이 ID 순서대로 맞춘다. */
    @Query("""
            select new com.kb.wms.inventory.application.port.in.result.InventoryTransactionView(
                t.transactionId, t.inventoryLotId, ws.warehouseId, ws.sectionId, ws.sectionCode,
                s.skuId, s.skuCode, l.lotId, l.lotNumber,
                t.transactionType, t.quantityDelta, t.beforeQuantity, t.afterQuantity,
                t.referenceType, t.referenceId, t.reason, t.createdBy, cu.name, t.createdAt)
            from InventoryTransactionJpaEntity t
            join InventoryLotJpaEntity il on il.inventoryLotId = t.inventoryLotId
            join LotJpaEntity l on l.lotId = il.lotId
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            left join UserJpaEntity cu on cu.userId = t.createdBy
            where t.transactionId in :ids
            """)
    List<InventoryTransactionView> findViewsByIds(@Param("ids") Collection<Long> ids);
}
