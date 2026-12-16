package com.kb.wms.inventory.adapter.out.persistence.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.kb.wms.inventory.adapter.out.persistence.entity.InventorySkuSummaryJpaEntity;
import com.kb.wms.inventory.application.port.in.result.InventorySkuSummary;

/**
 * 전체 재고(SKU별) 목록 조회. 재고 행을 매번 합산하지 않고 SKU×창고 합계(ADR-036)를 읽는다.
 * 창고 조건은 합계 행의 창고로 거른다. 정렬·커서 조건은 저장소 어댑터가 만든다(#417).
 */
public interface InventorySkuSummaryJpaRepository extends JpaRepository<InventorySkuSummaryJpaEntity, Long> {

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
