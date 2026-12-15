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

import com.kb.wms.inventory.adapter.out.persistence.entity.InventoryLotJpaEntity;
import com.kb.wms.inventory.application.port.in.result.InventoryDetail;
import com.kb.wms.inventory.application.port.in.result.InventoryLotView;
import com.kb.wms.inventory.application.port.in.result.InventorySectionSummary;
import com.kb.wms.inventory.application.port.in.result.InventorySkuSummary;
import com.kb.wms.inventory.application.port.in.result.LowStockItem;
import com.kb.wms.inventory.domain.enums.QualityStatus;

import jakarta.persistence.LockModeType;

/**
 * 가용 수량 기준(여러 쿼리 공통): 재고 품질 상태와 로트 상태가 모두 AVAILABLE인 행의 on_hand - allocated.
 */
public interface InventoryLotJpaRepository extends JpaRepository<InventoryLotJpaEntity, Long> {

    @Query("select il.sectionId from InventoryLotJpaEntity il where il.inventoryLotId = :id")
    Optional<Long> findSectionIdById(@Param("id") Long inventoryLotId);

    @Query("select distinct il.lotId from InventoryLotJpaEntity il where il.inventoryLotId in :ids")
    List<Long> findLotIdsByIds(@Param("ids") Collection<Long> inventoryLotIds);

    // ---------- 잠금 조회 (SELECT ... FOR UPDATE) ----------

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select il from InventoryLotJpaEntity il where il.inventoryLotId = :id")
    Optional<InventoryLotJpaEntity> findByIdForUpdate(@Param("id") Long inventoryLotId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select il from InventoryLotJpaEntity il
            where il.inventoryLotId in :ids
            order by il.inventoryLotId
            """)
    List<InventoryLotJpaEntity> findAllByIdInForUpdate(@Param("ids") Collection<Long> inventoryLotIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select il from InventoryLotJpaEntity il
            where il.sectionId = :sectionId and il.lotId = :lotId
            """)
    Optional<InventoryLotJpaEntity> findBySectionIdAndLotIdForUpdate(@Param("sectionId") Long sectionId,
                                                                     @Param("lotId") Long lotId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select il from InventoryLotJpaEntity il
            where il.lotId = :lotId
            order by il.inventoryLotId
            """)
    List<InventoryLotJpaEntity> findAllByLotIdForUpdate(@Param("lotId") Long lotId);

    // ---------- 조회 전용 (다른 도메인 테이블은 ID 조인으로 읽기만) ----------

    @Query("select count(s) > 0 from ProductSkuJpaEntity s where s.skuId = :skuId")
    boolean existsSkuId(@Param("skuId") Long skuId);

    @Query("select count(w) > 0 from WarehouseJpaEntity w where w.warehouseId = :warehouseId")
    boolean existsWarehouseId(@Param("warehouseId") Long warehouseId);

    @Query("select ws.warehouseId from WarehouseSectionJpaEntity ws where ws.sectionId = :sectionId")
    Optional<Long> findWarehouseIdBySectionId(@Param("sectionId") Long sectionId);

    @Query("select count(ws) > 0 from WarehouseSectionJpaEntity ws where ws.sectionId = :sectionId")
    boolean existsSectionId(@Param("sectionId") Long sectionId);

    @Query("select count(c) > 0 from CategoryJpaEntity c where c.categoryId = :categoryId")
    boolean existsCategoryId(@Param("categoryId") Long categoryId);

    @Query("select count(su) > 0 from SupplierJpaEntity su where su.supplierId = :supplierId")
    boolean existsSupplierId(@Param("supplierId") Long supplierId);

    @Query("""
            select count(il) > 0 from InventoryLotJpaEntity il
            where il.sectionId = :sectionId
              and (il.onHandQuantity > 0 or il.allocatedQuantity > 0)
            """)
    boolean existsStockInSection(@Param("sectionId") Long sectionId);

    @Query("""
            select count(il) > 0 from InventoryLotJpaEntity il
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            where ws.warehouseId = :warehouseId
              and (il.onHandQuantity > 0 or il.allocatedQuantity > 0)
            """)
    boolean existsStockInWarehouse(@Param("warehouseId") Long warehouseId);

    @Query(value = """
            select new com.kb.wms.inventory.application.port.in.result.InventorySkuSummary(
                s.skuId, s.skuCode, s.name, s.unit,
                sum(il.onHandQuantity),
                sum(case when il.qualityStatus = com.kb.wms.inventory.domain.enums.QualityStatus.AVAILABLE
                          and l.status = com.kb.wms.inventory.domain.enums.LotStatus.AVAILABLE
                         then il.onHandQuantity - il.allocatedQuantity else 0L end),
                sum(il.allocatedQuantity),
                sum(case when il.qualityStatus = com.kb.wms.inventory.domain.enums.QualityStatus.DEFECTIVE
                         then il.onHandQuantity else 0L end))
            from InventoryLotJpaEntity il
            join LotJpaEntity l on l.lotId = il.lotId
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            where (:skuId is null or s.skuId = :skuId)
              and (:warehouseId is null or ws.warehouseId = :warehouseId)
              and (:scoped = false or ws.warehouseId in :warehouseIds)
              and (:keyword is null
                   or lower(s.skuCode) like lower(concat('%', :keyword, '%'))
                   or lower(s.name) like lower(concat('%', :keyword, '%')))
            group by s.skuId, s.skuCode, s.name, s.unit
            """,
            countQuery = """
            select count(distinct s.skuId)
            from InventoryLotJpaEntity il
            join LotJpaEntity l on l.lotId = il.lotId
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            where (:skuId is null or s.skuId = :skuId)
              and (:warehouseId is null or ws.warehouseId = :warehouseId)
              and (:scoped = false or ws.warehouseId in :warehouseIds)
              and (:keyword is null
                   or lower(s.skuCode) like lower(concat('%', :keyword, '%'))
                   or lower(s.name) like lower(concat('%', :keyword, '%')))
            """)
    Page<InventorySkuSummary> findSkuSummaries(@Param("skuId") Long skuId,
                                               @Param("warehouseId") Long warehouseId,
                                               @Param("scoped") boolean scoped,
                                               @Param("warehouseIds") Collection<Long> warehouseIds,
                                               @Param("keyword") String keyword,
            Pageable pageable);

    /**
     * SKU별 재고 목록 1단계: 재고가 있는 SKU의 ID만 SKU 테이블 순서(코드·이름)로 뽑는다.
     * 재고 전체를 합산하지 않고 SKU마다 재고 존재 여부만 확인하므로 앞 50건에서 멈춘다. 정렬은 {@code s.*}일 때만 쓴다.
     * exists를 case 식으로 감싼 것은 의도다. 그대로 두면 MySQL이 semijoin으로 바꿔 재고 전체(40만 행)를 임시 테이블로
     * 만든 뒤 확인해, 목록·건수가 각각 0.8초 걸렸다. case 식 안의 exists는 SKU마다 인덱스로 확인한다(목록 1ms, 건수 0.3초).
     */
    @Query("""
            select s.skuId
            from ProductSkuJpaEntity s
            where (:skuId is null or s.skuId = :skuId)
              and (:keyword is null
                   or lower(s.skuCode) like lower(concat('%', :keyword, '%'))
                   or lower(s.name) like lower(concat('%', :keyword, '%')))
              and (case when exists (
                    select 1
                    from InventoryLotJpaEntity il
                    join LotJpaEntity l on l.lotId = il.lotId
                    join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
                    where l.skuId = s.skuId
                      and (:warehouseId is null or ws.warehouseId = :warehouseId)
                      and (:scoped = false or ws.warehouseId in :warehouseIds))
                   then 1 else 0 end) = 1
            """)
    Page<Long> findSkuIdsWithStock(@Param("skuId") Long skuId,
                                   @Param("warehouseId") Long warehouseId,
                                   @Param("scoped") boolean scoped,
                                   @Param("warehouseIds") Collection<Long> warehouseIds,
                                   @Param("keyword") String keyword,
                                   Pageable pageable);

    /** SKU별 재고 목록 2단계: 뽑아 둔 SKU의 재고만 합산한다. 창고 조건은 합계에도 그대로 적용한다. */
    @Query("""
            select new com.kb.wms.inventory.application.port.in.result.InventorySkuSummary(
                s.skuId, s.skuCode, s.name, s.unit,
                sum(il.onHandQuantity),
                sum(case when il.qualityStatus = com.kb.wms.inventory.domain.enums.QualityStatus.AVAILABLE
                          and l.status = com.kb.wms.inventory.domain.enums.LotStatus.AVAILABLE
                         then il.onHandQuantity - il.allocatedQuantity else 0L end),
                sum(il.allocatedQuantity),
                sum(case when il.qualityStatus = com.kb.wms.inventory.domain.enums.QualityStatus.DEFECTIVE
                         then il.onHandQuantity else 0L end))
            from InventoryLotJpaEntity il
            join LotJpaEntity l on l.lotId = il.lotId
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            where s.skuId in :skuIds
              and (:warehouseId is null or ws.warehouseId = :warehouseId)
              and (:scoped = false or ws.warehouseId in :warehouseIds)
            group by s.skuId, s.skuCode, s.name, s.unit
            """)
    List<InventorySkuSummary> findSkuSummariesByIds(@Param("skuIds") Collection<Long> skuIds,
                                                    @Param("warehouseId") Long warehouseId,
                                                    @Param("scoped") boolean scoped,
                                                    @Param("warehouseIds") Collection<Long> warehouseIds);

    @Query(value = """
            select new com.kb.wms.inventory.application.port.in.result.InventorySectionSummary(
                w.warehouseId, w.name, ws.sectionId, ws.sectionCode, ws.name,
                s.skuId, s.skuCode, s.name, s.unit, c.categoryId, c.name,
                sum(il.onHandQuantity),
                sum(case when il.qualityStatus = com.kb.wms.inventory.domain.enums.QualityStatus.AVAILABLE
                          and l.status = com.kb.wms.inventory.domain.enums.LotStatus.AVAILABLE
                         then il.onHandQuantity - il.allocatedQuantity else 0L end),
                sum(il.allocatedQuantity),
                sum(case when il.qualityStatus = com.kb.wms.inventory.domain.enums.QualityStatus.DEFECTIVE
                         then il.onHandQuantity else 0L end))
            from InventoryLotJpaEntity il
            join LotJpaEntity l on l.lotId = il.lotId
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            join ProductJpaEntity p on p.productId = s.productId
            join CategoryJpaEntity c on c.categoryId = p.categoryId
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            join WarehouseJpaEntity w on w.warehouseId = ws.warehouseId
            where il.onHandQuantity > 0
              and (:warehouseId is null or w.warehouseId = :warehouseId)
              and (:scoped = false or w.warehouseId in :warehouseIds)
              and (:sectionId is null or ws.sectionId = :sectionId)
              and (:categoryId is null or c.categoryId = :categoryId)
              and (:skuId is null or s.skuId = :skuId)
              and (:keyword is null
                   or lower(s.skuCode) like lower(concat('%', :keyword, '%'))
                   or lower(s.name) like lower(concat('%', :keyword, '%')))
            group by w.warehouseId, w.name, ws.sectionId, ws.sectionCode, ws.name,
                     s.skuId, s.skuCode, s.name, s.unit, c.categoryId, c.name
            """,
            countQuery = """
            select count(distinct concat(cast(ws.sectionId as string), '-', cast(s.skuId as string)))
            from InventoryLotJpaEntity il
            join LotJpaEntity l on l.lotId = il.lotId
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            join ProductJpaEntity p on p.productId = s.productId
            join CategoryJpaEntity c on c.categoryId = p.categoryId
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            join WarehouseJpaEntity w on w.warehouseId = ws.warehouseId
            where il.onHandQuantity > 0
              and (:warehouseId is null or w.warehouseId = :warehouseId)
              and (:scoped = false or w.warehouseId in :warehouseIds)
              and (:sectionId is null or ws.sectionId = :sectionId)
              and (:categoryId is null or c.categoryId = :categoryId)
              and (:skuId is null or s.skuId = :skuId)
              and (:keyword is null
                   or lower(s.skuCode) like lower(concat('%', :keyword, '%'))
                   or lower(s.name) like lower(concat('%', :keyword, '%')))
            """)
    Page<InventorySectionSummary> findSectionSummaries(@Param("warehouseId") Long warehouseId,
                                                       @Param("sectionId") Long sectionId,
                                                       @Param("categoryId") Long categoryId,
                                                       @Param("skuId") Long skuId,
                                                       @Param("scoped") boolean scoped,
                                                       @Param("warehouseIds") Collection<Long> warehouseIds,
                                                       @Param("keyword") String keyword,
            Pageable pageable);

    @Query(value = """
            select new com.kb.wms.inventory.application.port.in.result.InventoryLotView(
                il.inventoryLotId, l.lotId, l.lotNumber, s.skuId, s.skuCode, s.name,
                ws.warehouseId, ws.sectionId, ws.sectionCode, ws.name,
                il.onHandQuantity, il.allocatedQuantity,
                case when il.qualityStatus = com.kb.wms.inventory.domain.enums.QualityStatus.AVAILABLE
                      and l.status = com.kb.wms.inventory.domain.enums.LotStatus.AVAILABLE
                     then il.onHandQuantity - il.allocatedQuantity else 0L end,
                il.qualityStatus, l.expiryDate, il.lastCountedAt)
            from InventoryLotJpaEntity il
            join LotJpaEntity l on l.lotId = il.lotId
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            where (:skuId is null or s.skuId = :skuId)
              and (:warehouseId is null or ws.warehouseId = :warehouseId)
              and (:scoped = false or ws.warehouseId in :warehouseIds)
              and (:sectionId is null or il.sectionId = :sectionId)
              and (:lotId is null or il.lotId = :lotId)
              and (:expiringBefore is null or l.expiryDate <= :expiringBefore)
              and (:qualityStatus is null or il.qualityStatus = :qualityStatus)
              and (:includeEmpty = true or il.onHandQuantity > 0)
            """,
            countQuery = LOT_VIEW_COUNT)
    Page<InventoryLotView> findLotViews(@Param("skuId") Long skuId,
                                        @Param("warehouseId") Long warehouseId,
                                        @Param("sectionId") Long sectionId,
                                        @Param("lotId") Long lotId,
                                        @Param("expiringBefore") LocalDate expiringBefore,
                                        @Param("qualityStatus") QualityStatus qualityStatus,
                                        @Param("includeEmpty") boolean includeEmpty,
                                        @Param("scoped") boolean scoped,
                                        @Param("warehouseIds") Collection<Long> warehouseIds,
            Pageable pageable);

    /**
     * 로트별 재고 건수. 재고 테이블만 세고 다른 테이블 조건은 조건이 있을 때만 하위 쿼리로 확인한다.
     * 네 테이블을 조인해 세면 조건이 없어도 0.9초, 재고 테이블만 세면 0.08초다.
     */
    String LOT_VIEW_COUNT = """
            select count(il)
            from InventoryLotJpaEntity il
            where (:skuId is null or il.lotId in (
                    select l.lotId from LotJpaEntity l where l.skuId = :skuId))
              and (:warehouseId is null or il.sectionId in (
                    select ws.sectionId from WarehouseSectionJpaEntity ws where ws.warehouseId = :warehouseId))
              and (:scoped = false or il.sectionId in (
                    select ws.sectionId from WarehouseSectionJpaEntity ws where ws.warehouseId in :warehouseIds))
              and (:sectionId is null or il.sectionId = :sectionId)
              and (:lotId is null or il.lotId = :lotId)
              and (:expiringBefore is null or il.lotId in (
                    select l.lotId from LotJpaEntity l where l.expiryDate <= :expiringBefore))
              and (:qualityStatus is null or il.qualityStatus = :qualityStatus)
              and (:includeEmpty = true or il.onHandQuantity > 0)
            """;

    /**
     * 로트별 재고 1단계: 정렬이 재고·로트 컬럼뿐일 때 재고 ID만 정렬순으로 뽑는다.
     * 화면용 네 테이블 조인을 40만 행 전부에 하지 않고 정렬에 필요한 로트만 붙여 1.1초에서 0.6초가 됐다.
     */
    @Query(value = """
            select il.inventoryLotId
            from InventoryLotJpaEntity il
            join LotJpaEntity l on l.lotId = il.lotId
            where (:skuId is null or l.skuId = :skuId)
              and (:warehouseId is null or il.sectionId in (
                    select ws.sectionId from WarehouseSectionJpaEntity ws where ws.warehouseId = :warehouseId))
              and (:scoped = false or il.sectionId in (
                    select ws.sectionId from WarehouseSectionJpaEntity ws where ws.warehouseId in :warehouseIds))
              and (:sectionId is null or il.sectionId = :sectionId)
              and (:lotId is null or il.lotId = :lotId)
              and (:expiringBefore is null or l.expiryDate <= :expiringBefore)
              and (:qualityStatus is null or il.qualityStatus = :qualityStatus)
              and (:includeEmpty = true or il.onHandQuantity > 0)
            """,
            countQuery = LOT_VIEW_COUNT)
    Page<Long> findLotViewIds(@Param("skuId") Long skuId,
                              @Param("warehouseId") Long warehouseId,
                              @Param("sectionId") Long sectionId,
                              @Param("lotId") Long lotId,
                              @Param("expiringBefore") LocalDate expiringBefore,
                              @Param("qualityStatus") QualityStatus qualityStatus,
                              @Param("includeEmpty") boolean includeEmpty,
                              @Param("scoped") boolean scoped,
                              @Param("warehouseIds") Collection<Long> warehouseIds,
                              Pageable pageable);

    /** 로트별 재고 2단계: 뽑아 둔 ID의 화면용 행만 조인해 읽는다. 순서는 호출한 쪽이 ID 순서대로 맞춘다. */
    @Query("""
            select new com.kb.wms.inventory.application.port.in.result.InventoryLotView(
                il.inventoryLotId, l.lotId, l.lotNumber, s.skuId, s.skuCode, s.name,
                ws.warehouseId, ws.sectionId, ws.sectionCode, ws.name,
                il.onHandQuantity, il.allocatedQuantity,
                case when il.qualityStatus = com.kb.wms.inventory.domain.enums.QualityStatus.AVAILABLE
                      and l.status = com.kb.wms.inventory.domain.enums.LotStatus.AVAILABLE
                     then il.onHandQuantity - il.allocatedQuantity else 0L end,
                il.qualityStatus, l.expiryDate, il.lastCountedAt)
            from InventoryLotJpaEntity il
            join LotJpaEntity l on l.lotId = il.lotId
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            where il.inventoryLotId in :ids
            """)
    List<InventoryLotView> findLotViewsByIds(@Param("ids") Collection<Long> ids);

    @Query("""
            select new com.kb.wms.inventory.application.port.in.result.InventoryDetail(
                il.inventoryLotId, w.warehouseId, w.name, ws.sectionId, ws.sectionCode, ws.name,
                s.skuId, s.skuCode, s.name, s.unit,
                l.lotId, l.lotNumber, l.supplierId, su.name, l.manufacturedDate, l.expiryDate, l.status, l.unitCost,
                il.onHandQuantity, il.allocatedQuantity,
                case when il.qualityStatus = com.kb.wms.inventory.domain.enums.QualityStatus.AVAILABLE
                      and l.status = com.kb.wms.inventory.domain.enums.LotStatus.AVAILABLE
                     then il.onHandQuantity - il.allocatedQuantity else 0L end,
                il.qualityStatus, il.lastCountedAt, il.createdAt, il.updatedAt)
            from InventoryLotJpaEntity il
            join LotJpaEntity l on l.lotId = il.lotId
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            join WarehouseJpaEntity w on w.warehouseId = ws.warehouseId
            left join SupplierJpaEntity su on su.supplierId = l.supplierId
            where il.inventoryLotId = :id
            """)
    Optional<InventoryDetail> findDetail(@Param("id") Long inventoryLotId);

    /**
     * 가용 재고를 SKU별로 먼저 합산한 뒤 SKU와 left join해, 재고가 없는 SKU도 가용 0으로 포함한다.
     * 창고 필터는 합산 쪽에서 적용해, 다른 창고 재고만 있는 SKU도 가용 0으로 남긴다.
     * 정렬은 호출자가 Pageable로 준다(가용 합계 식은 {@code coalesce(a.available, 0L)}).
     */
    @Query(value = """
            select new com.kb.wms.inventory.application.port.in.result.LowStockItem(
                s.skuId, s.skuCode, s.name, s.unit, s.safetyStockQuantity, coalesce(a.available, 0L))
            from ProductSkuJpaEntity s
            left join (
                select l.skuId as skuId,
                       sum(case when il.qualityStatus = com.kb.wms.inventory.domain.enums.QualityStatus.AVAILABLE
                                 and l.status = com.kb.wms.inventory.domain.enums.LotStatus.AVAILABLE
                                then il.onHandQuantity - il.allocatedQuantity else 0L end) as available
                from InventoryLotJpaEntity il
                join LotJpaEntity l on l.lotId = il.lotId
                join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
                where (:warehouseId is null or ws.warehouseId = :warehouseId)
                  and (:scoped = false or ws.warehouseId in :warehouseIds)
                group by l.skuId
            ) a on a.skuId = s.skuId
            where s.status = com.kb.wms.product.domain.enums.ProductStatus.ACTIVE
              and s.safetyStockQuantity > 0
              and coalesce(a.available, 0L) < s.safetyStockQuantity
              and (:keyword is null
                   or lower(s.skuCode) like lower(concat('%', :keyword, '%'))
                   or lower(s.name) like lower(concat('%', :keyword, '%')))
            """,
            countQuery = """
            select count(s)
            from ProductSkuJpaEntity s
            left join (
                select l.skuId as skuId,
                       sum(case when il.qualityStatus = com.kb.wms.inventory.domain.enums.QualityStatus.AVAILABLE
                                 and l.status = com.kb.wms.inventory.domain.enums.LotStatus.AVAILABLE
                                then il.onHandQuantity - il.allocatedQuantity else 0L end) as available
                from InventoryLotJpaEntity il
                join LotJpaEntity l on l.lotId = il.lotId
                join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
                where (:warehouseId is null or ws.warehouseId = :warehouseId)
                  and (:scoped = false or ws.warehouseId in :warehouseIds)
                group by l.skuId
            ) a on a.skuId = s.skuId
            where s.status = com.kb.wms.product.domain.enums.ProductStatus.ACTIVE
              and s.safetyStockQuantity > 0
              and coalesce(a.available, 0L) < s.safetyStockQuantity
              and (:keyword is null
                   or lower(s.skuCode) like lower(concat('%', :keyword, '%'))
                   or lower(s.name) like lower(concat('%', :keyword, '%')))
            """)
    Page<LowStockItem> findLowStock(@Param("warehouseId") Long warehouseId,
                                    @Param("scoped") boolean scoped,
                                    @Param("warehouseIds") Collection<Long> warehouseIds,
                                    @Param("keyword") String keyword,
                                    Pageable pageable);

    @Query("""
            select new com.kb.wms.inventory.application.port.in.result.InventoryLotView(
                il.inventoryLotId, l.lotId, l.lotNumber, s.skuId, s.skuCode, s.name,
                ws.warehouseId, ws.sectionId, ws.sectionCode, ws.name,
                il.onHandQuantity, il.allocatedQuantity, il.onHandQuantity - il.allocatedQuantity,
                il.qualityStatus, l.expiryDate, il.lastCountedAt)
            from InventoryLotJpaEntity il
            join LotJpaEntity l on l.lotId = il.lotId
            join ProductSkuJpaEntity s on s.skuId = l.skuId
            join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId
            where ws.warehouseId = :warehouseId
              and l.skuId = :skuId
              and il.qualityStatus = com.kb.wms.inventory.domain.enums.QualityStatus.AVAILABLE
              and l.status = com.kb.wms.inventory.domain.enums.LotStatus.AVAILABLE
              and ws.status = com.kb.wms.warehouse.domain.enums.WarehouseStatus.ACTIVE
              and il.onHandQuantity > il.allocatedQuantity
            order by case when l.expiryDate is null then 1 else 0 end, l.expiryDate, l.createdAt, il.inventoryLotId
            """)
    List<InventoryLotView> findAllocatableStocks(@Param("warehouseId") Long warehouseId,
                                                 @Param("skuId") Long skuId);
}
