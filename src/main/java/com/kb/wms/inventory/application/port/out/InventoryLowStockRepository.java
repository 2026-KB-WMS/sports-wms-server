package com.kb.wms.inventory.application.port.out;

/**
 * 재고 부족 테이블(ADR-040) 다시 계산 포트.
 */
public interface InventoryLowStockRepository {

    /**
     * 조건에 맞는 (창고, SKU)의 부족 행을 지금 합계·안전 재고·SKU 상태로 다시 만든다. null인 조건은 전체다.
     * 바뀐 SKU·창고 행을 먼저 내보낸 뒤 계산한다.
     */
    void refresh(Long skuId, Long warehouseId);
}
