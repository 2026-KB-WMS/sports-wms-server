package com.kb.wms.inventory.adapter.out.persistence.entity;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 안전 재고보다 가용 재고가 적은 (창고, SKU)(ADR-040). 조회 쿼리용 매핑이며, 쓰기는 {@code InventoryLowStockRecorder}가 SQL로 다시 계산한다.
 */
@Entity
@Immutable
@Table(name = "inventory_low_stock",
        uniqueConstraints = @UniqueConstraint(name = "uk_inventory_low_stock_warehouse_sku",
                columnNames = {"warehouse_id", "sku_id"}),
        indexes = {
                @Index(name = "idx_inventory_low_stock_warehouse_shortage",
                        columnList = "warehouse_id, shortage_quantity, sku_id"),
                @Index(name = "idx_inventory_low_stock_sku", columnList = "sku_id")})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InventoryLowStockJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "inventory_low_stock_id")
    private Long inventoryLowStockId;

    @Column(name = "warehouse_id", nullable = false)
    private Long warehouseId;

    @Column(name = "sku_id", nullable = false)
    private Long skuId;

    @Column(name = "available_quantity", nullable = false)
    private Long availableQuantity;

    @Column(name = "shortage_quantity", nullable = false)
    private Long shortageQuantity;
}
