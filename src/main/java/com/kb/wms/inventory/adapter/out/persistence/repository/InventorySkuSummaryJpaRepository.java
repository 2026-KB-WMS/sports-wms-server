package com.kb.wms.inventory.adapter.out.persistence.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.kb.wms.inventory.adapter.out.persistence.entity.InventorySkuSummaryJpaEntity;
import com.kb.wms.inventory.application.port.in.result.InventorySkuSummary;

/**
 * 전체 재고(SKU별) 목록 조회. 재고 행을 매번 합산하지 않고 SKU×창고 합계(ADR-036)를 읽는다.
 * 창고 조건은 합계 행의 창고로 거른다. 정렬은 호출자가 Pageable로 준다(수량 정렬식은 {@code sum(x.*)}).
 */
public interface InventorySkuSummaryJpaRepository extends JpaRepository<InventorySkuSummaryJpaEntity, Long> {

    /** SKU 컬럼({@code s.*}) 정렬: 재고가 있는 SKU의 ID를 SKU 테이블 순서로 뽑는다(인덱스 순서로 앞 몇 건에서 멈춘다). */
    @Query("""
            select s.skuId
            from ProductSkuJpaEntity s
            where (:skuId is null or s.skuId = :skuId)
              and (:keyword is null
                   or lower(s.skuCode) like lower(concat('%', :keyword, '%'))
                   or lower(s.name) like lower(concat('%', :keyword, '%')))
              and exists (
                    select 1 from InventorySkuSummaryJpaEntity x
                    where x.skuId = s.skuId
                      and (:warehouseId is null or x.warehouseId = :warehouseId)
                      and (:scoped = false or x.warehouseId in :warehouseIds))
            """)
    Page<Long> findSkuIdsBySkuColumns(@Param("skuId") Long skuId,
                                      @Param("warehouseId") Long warehouseId,
                                      @Param("scoped") boolean scoped,
                                      @Param("warehouseIds") Collection<Long> warehouseIds,
                                      @Param("keyword") String keyword,
                                      Pageable pageable);

    /** 수량 합계 정렬: 합계 행만 SKU별로 묶어 정렬하고 SKU ID를 뽑는다. 동점 정렬은 {@code x.skuId}로 넘긴다. */
    @Query(value = """
            select x.skuId
            from InventorySkuSummaryJpaEntity x
            where (:skuId is null or x.skuId = :skuId)
              and (:warehouseId is null or x.warehouseId = :warehouseId)
              and (:scoped = false or x.warehouseId in :warehouseIds)
              and (:keyword is null or x.skuId in (
                    select s.skuId from ProductSkuJpaEntity s
                    where lower(s.skuCode) like lower(concat('%', :keyword, '%'))
                       or lower(s.name) like lower(concat('%', :keyword, '%'))))
            group by x.skuId
            """,
            countQuery = """
            select count(distinct x.skuId)
            from InventorySkuSummaryJpaEntity x
            where (:skuId is null or x.skuId = :skuId)
              and (:warehouseId is null or x.warehouseId = :warehouseId)
              and (:scoped = false or x.warehouseId in :warehouseIds)
              and (:keyword is null or x.skuId in (
                    select s.skuId from ProductSkuJpaEntity s
                    where lower(s.skuCode) like lower(concat('%', :keyword, '%'))
                       or lower(s.name) like lower(concat('%', :keyword, '%'))))
            """)
    Page<Long> findSkuIdsByQuantity(@Param("skuId") Long skuId,
                                    @Param("warehouseId") Long warehouseId,
                                    @Param("scoped") boolean scoped,
                                    @Param("warehouseIds") Collection<Long> warehouseIds,
                                    @Param("keyword") String keyword,
                                    Pageable pageable);

    /** 2단계: 뽑아 둔 SKU의 합계를 읽는다. 창고 조건은 합계에도 그대로 적용한다. */
    @Query("""
            select new com.kb.wms.inventory.application.port.in.result.InventorySkuSummary(
                s.skuId, s.skuCode, s.name, s.unit,
                sum(x.totalQuantity), sum(x.availableQuantity), sum(x.allocatedQuantity), sum(x.defectiveQuantity))
            from InventorySkuSummaryJpaEntity x
            join ProductSkuJpaEntity s on s.skuId = x.skuId
            where x.skuId in :skuIds
              and (:warehouseId is null or x.warehouseId = :warehouseId)
              and (:scoped = false or x.warehouseId in :warehouseIds)
            group by s.skuId, s.skuCode, s.name, s.unit
            """)
    List<InventorySkuSummary> findSkuSummariesByIds(@Param("skuIds") Collection<Long> skuIds,
                                                    @Param("warehouseId") Long warehouseId,
                                                    @Param("scoped") boolean scoped,
                                                    @Param("warehouseIds") Collection<Long> warehouseIds);
}
