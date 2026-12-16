package com.kb.wms.inventory.application.port.in;

/**
 * 상품·창고 도메인이 안전 재고·SKU 상태·창고를 바꾼 뒤 같은 트랜잭션에서 재고 부족 테이블을 맞춘다(ADR-040).
 */
public interface InventoryLowStockUseCase {

    /** SKU를 등록하거나 안전 재고·상태를 바꾼 뒤 부른다. 모든 창고의 그 SKU 부족 행을 다시 계산한다. */
    void refreshSku(Long skuId);

    /** 창고를 등록한 뒤 부른다. 그 창고의 모든 SKU 부족 행을 다시 계산한다. */
    void refreshWarehouse(Long warehouseId);
}
