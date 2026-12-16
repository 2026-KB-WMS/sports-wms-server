package com.kb.wms.inventory.application.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kb.wms.inventory.application.port.in.InventoryLowStockUseCase;
import com.kb.wms.inventory.application.port.out.InventoryLowStockRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class InventoryLowStockService implements InventoryLowStockUseCase {

    private final InventoryLowStockRepository inventoryLowStockRepository;

    @Override
    @Transactional
    public void refreshSku(Long skuId) {
        inventoryLowStockRepository.refresh(skuId, null);
    }

    @Override
    @Transactional
    public void refreshWarehouse(Long warehouseId) {
        inventoryLowStockRepository.refresh(null, warehouseId);
    }
}
