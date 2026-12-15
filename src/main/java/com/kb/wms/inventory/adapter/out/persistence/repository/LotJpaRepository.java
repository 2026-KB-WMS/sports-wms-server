package com.kb.wms.inventory.adapter.out.persistence.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.kb.wms.inventory.adapter.out.persistence.entity.LotJpaEntity;
import com.kb.wms.inventory.application.port.in.result.LotInboundView;
import com.kb.wms.inventory.application.port.in.result.LotSummary;

import jakarta.persistence.LockModeType;

public interface LotJpaRepository extends JpaRepository<LotJpaEntity, Long> {

    Optional<LotJpaEntity> findBySkuIdAndSupplierIdAndLotNumber(Long skuId, Long supplierId, String lotNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from LotJpaEntity l where l.lotId = :lotId")
    Optional<LotJpaEntity> findByIdForUpdate(@Param("lotId") Long lotId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from LotJpaEntity l where l.lotId in :lotIds order by l.lotId")
    List<LotJpaEntity> findAllByIdInForUpdate(@Param("lotIds") Collection<Long> lotIds);

    /**
     * 로트 목록 조건. 담당 창고 범위는 상관 EXISTS 두 개를 OR로 묶으면 로트마다 두 번씩 확인해 40만 건에서 2.5초가 걸려,
     * 창고의 로트 ID 집합에 드는지(IN)로 확인한다(0.56초).
     */
    String LOT_FILTER = """
            where (:lotId is null or l.lotId = :lotId)
              and (:skuId is null or l.skuId = :skuId)
              and (:supplierId is null or l.supplierId = :supplierId)
              and (:expiringBefore is null or l.expiryDate <= :expiringBefore)
              and (:keyword is null or lower(l.lotNumber) like lower(concat('%', :keyword, '%')))
              and (:scoped = false
                   or l.lotId in (select il.lotId from InventoryLotJpaEntity il
                                  join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
                                  where ws.warehouseId in :warehouseIds)
                   or l.lotId in (select ibl.lotId from InboundLineJpaEntity ibl
                                  join InboundJpaEntity ib on ib.inboundId = ibl.inboundId
                                  where ib.warehouseId in :warehouseIds
                                    and ib.status = com.kb.wms.inbound.domain.enums.InboundStatus.COMPLETED))
            """;

    /** 로트 목록 건수. 로트의 SKU는 필수라 SKU를 조인하지 않고 로트만 센다(조인하면 0.6초, 안 하면 0.01초). */
    String LOT_COUNT = "select count(l) from LotJpaEntity l " + LOT_FILTER;

    /** 로트 + SKU + 공급처명 조회. 단건 조회(lotId)에 쓴다. */
    @Query(value = """
            select new com.kb.wms.inventory.application.port.in.result.LotSummary(
                l.lotId, l.lotNumber, s.skuId, s.skuCode, s.name, l.supplierId, su.name,
                l.manufacturedDate, l.expiryDate, l.status, l.unitCost, l.createdAt, l.updatedAt)
            from LotJpaEntity l
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            left join SupplierJpaEntity su on su.supplierId = l.supplierId
            """ + LOT_FILTER,
            countQuery = LOT_COUNT)
    Page<LotSummary> findSummaries(@Param("lotId") Long lotId,
                                   @Param("skuId") Long skuId,
                                   @Param("supplierId") Long supplierId,
                                   @Param("expiringBefore") LocalDate expiringBefore,
                                   @Param("keyword") String keyword,
                                   @Param("scoped") boolean scoped,
                                   @Param("warehouseIds") Collection<Long> warehouseIds,
            Pageable pageable);

    /** 로트 목록 1단계: 정렬이 로트 컬럼({@code l.*})뿐이면 로트만 읽어 ID를 정렬순으로 뽑는다. */
    @Query(value = "select l.lotId from LotJpaEntity l " + LOT_FILTER, countQuery = LOT_COUNT)
    Page<Long> findSummaryIds(@Param("lotId") Long lotId,
                              @Param("skuId") Long skuId,
                              @Param("supplierId") Long supplierId,
                              @Param("expiringBefore") LocalDate expiringBefore,
                              @Param("keyword") String keyword,
                              @Param("scoped") boolean scoped,
                              @Param("warehouseIds") Collection<Long> warehouseIds,
                              Pageable pageable);

    /** 로트 목록 1단계: SKU 컬럼({@code s.*}) 정렬은 SKU만 조인한다. */
    @Query(value = """
            select l.lotId from LotJpaEntity l
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            """ + LOT_FILTER,
            countQuery = LOT_COUNT)
    Page<Long> findSummaryIdsBySkuColumns(@Param("lotId") Long lotId,
                                          @Param("skuId") Long skuId,
                                          @Param("supplierId") Long supplierId,
                                          @Param("expiringBefore") LocalDate expiringBefore,
                                          @Param("keyword") String keyword,
                                          @Param("scoped") boolean scoped,
                                          @Param("warehouseIds") Collection<Long> warehouseIds,
                                          Pageable pageable);

    /** 로트 목록 1단계: 공급처 컬럼({@code su.*}) 정렬은 공급처만 조인한다. 공급처 없는 로트도 남도록 left join. */
    @Query(value = """
            select l.lotId from LotJpaEntity l
            left join SupplierJpaEntity su on su.supplierId = l.supplierId
            """ + LOT_FILTER,
            countQuery = LOT_COUNT)
    Page<Long> findSummaryIdsBySupplierColumns(@Param("lotId") Long lotId,
                                               @Param("skuId") Long skuId,
                                               @Param("supplierId") Long supplierId,
                                               @Param("expiringBefore") LocalDate expiringBefore,
                                               @Param("keyword") String keyword,
                                               @Param("scoped") boolean scoped,
                                               @Param("warehouseIds") Collection<Long> warehouseIds,
                                               Pageable pageable);

    /** 로트 목록 2단계: 뽑아 둔 ID의 화면용 행만 조인해 읽는다. 순서는 호출한 쪽이 ID 순서대로 맞춘다. */
    @Query("""
            select new com.kb.wms.inventory.application.port.in.result.LotSummary(
                l.lotId, l.lotNumber, s.skuId, s.skuCode, s.name, l.supplierId, su.name,
                l.manufacturedDate, l.expiryDate, l.status, l.unitCost, l.createdAt, l.updatedAt)
            from LotJpaEntity l
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            left join SupplierJpaEntity su on su.supplierId = l.supplierId
            where l.lotId in :ids
            """)
    List<LotSummary> findSummariesByIds(@Param("ids") Collection<Long> ids);

    /**
     * 로트가 입고된 이력. InboundLine.lot_id가 이 로트인 항목을 입고 헤더와 조인한다(조회 전용, ADR-007).
     * 입고 완료(COMPLETED) 건만 대상으로 한다.
     */
    @Query("""
            select new com.kb.wms.inventory.application.port.in.result.LotInboundView(
                i.inboundId, i.inboundNo, i.warehouseId, i.receivedAt,
                il.receivedQuantity, il.acceptedQuantity, il.defectiveQuantity, il.receivedUnitPrice)
            from InboundLineJpaEntity il
            join InboundJpaEntity i on i.inboundId = il.inboundId
            where il.lotId = :lotId
              and i.status = com.kb.wms.inbound.domain.enums.InboundStatus.COMPLETED
            order by i.receivedAt desc, i.inboundId desc, il.inboundLineId
            """)
    List<LotInboundView> findInbounds(@Param("lotId") Long lotId);
}
