package com.kb.wms.product.application.port.out;

/**
 * SKU의 안전 재고·상태가 바뀐 뒤 같은 트랜잭션에서 재고 도메인의 재고 부족 테이블을 맞춘다(ADR-040).
 */
public interface LowStockRefreshPort {

    void refreshSku(Long skuId);
}
