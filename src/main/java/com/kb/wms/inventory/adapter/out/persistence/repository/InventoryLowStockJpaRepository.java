package com.kb.wms.inventory.adapter.out.persistence.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.kb.wms.inventory.adapter.out.persistence.entity.InventoryLowStockJpaEntity;
import com.kb.wms.inventory.application.port.in.result.LowStockItem;

/**
 * 재고 부족 목록 조회(ADR-040). 정렬·커서 조건은 저장소 어댑터가 만든다.
 */
public interface InventoryLowStockJpaRepository extends JpaRepository<InventoryLowStockJpaEntity, Long> {

    /** 2단계: 뽑아 둔 SKU의 그 창고 부족 행을 읽는다. 부족 수량은 결과 생성자가 안전 재고 - 가용으로 계산한다. */
    @Query("""
            select new com.kb.wms.inventory.application.port.in.result.LowStockItem(
                s.skuId, s.skuCode, s.name, s.unit, s.safetyStockQuantity, ls.availableQuantity)
            from InventoryLowStockJpaEntity ls
            join ProductSkuJpaEntity s on s.skuId = ls.skuId
            where ls.warehouseId = :warehouseId and ls.skuId in :skuIds
            """)
    List<LowStockItem> findItems(@Param("warehouseId") Long warehouseId, @Param("skuIds") Collection<Long> skuIds);
}
