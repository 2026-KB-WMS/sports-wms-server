package com.kb.wms.warehouse.adapter.out.inventory;

import org.springframework.stereotype.Component;

import com.kb.wms.inventory.application.port.in.InventoryLowStockUseCase;
import com.kb.wms.warehouse.application.port.out.LowStockRefreshPort;

import lombok.RequiredArgsConstructor;

/**
 * 창고 도메인의 재고 부족 갱신 포트를 재고 도메인 유스케이스로 연결한다.
 */
@Component("warehouseLowStockRefreshAdapter")
@RequiredArgsConstructor
public class LowStockRefreshAdapter implements LowStockRefreshPort {

    private final InventoryLowStockUseCase inventoryLowStockUseCase;

    @Override
    public void refreshWarehouse(Long warehouseId) {
        inventoryLowStockUseCase.refreshWarehouse(warehouseId);
    }
}
