package com.kb.wms.product.adapter.out.inventory;

import org.springframework.stereotype.Component;

import com.kb.wms.inventory.application.port.in.InventoryLowStockUseCase;
import com.kb.wms.product.application.port.out.LowStockRefreshPort;

import lombok.RequiredArgsConstructor;

/**
 * 상품 도메인의 재고 부족 갱신 포트를 재고 도메인 유스케이스로 연결한다.
 */
@Component("productLowStockRefreshAdapter")
@RequiredArgsConstructor
public class LowStockRefreshAdapter implements LowStockRefreshPort {

    private final InventoryLowStockUseCase inventoryLowStockUseCase;

    @Override
    public void refreshSku(Long skuId) {
        inventoryLowStockUseCase.refreshSku(skuId);
    }
}
