package com.kb.wms.warehouse.application.port.out;

/**
 * 창고를 등록한 뒤 같은 트랜잭션에서 재고 도메인의 재고 부족 테이블에 그 창고를 넣는다(ADR-040).
 */
public interface LowStockRefreshPort {

    void refreshWarehouse(Long warehouseId);
}
