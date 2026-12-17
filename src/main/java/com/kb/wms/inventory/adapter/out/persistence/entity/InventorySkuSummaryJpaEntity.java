package com.kb.wms.inventory.adapter.out.persistence.entity;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * SKU×창고 재고 합계(ADR-036). 조회 쿼리용 매핑이며, 쓰기는 {@code InventorySkuSummaryRecorder}가 SQL로 차이만 더한다.
 */
@Entity
@Immutable
@Table(name = "inventory_sku_summary",
        uniqueConstraints = @UniqueConstraint(name = "uk_inventory_sku_summary_sku_warehouse",
                columnNames = {"sku_id", "warehouse_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InventorySkuSummaryJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "inventory_sku_summary_id")
    private Long inventorySkuSummaryId;

    @Column(name = "sku_id", nullable = false)
    private Long skuId;

    @Column(name = "warehouse_id", nullable = false)
    private Long warehouseId;

    @Column(name = "total_quantity", nullable = false)
    private Long totalQuantity;

    @Column(name = "available_quantity", nullable = false)
    private Long availableQuantity;

    @Column(name = "allocated_quantity", nullable = false)
    private Long allocatedQuantity;

    @Column(name = "defective_quantity", nullable = false)
    private Long defectiveQuantity;

    /** 정상 재고: 가용 로트의 품질 가용 보유 수량(ADR-043). */
    @Column(name = "sound_quantity", nullable = false)
    private Long soundQuantity;

    /** 격리 로트의 보유 수량(품질 무관). */
    @Column(name = "quarantined_quantity", nullable = false)
    private Long quarantinedQuantity;

    /** 폐기 로트의 보유 수량(품질 무관). */
    @Column(name = "disposed_quantity", nullable = false)
    private Long disposedQuantity;

    /** 만료 로트의 보유 수량(품질 무관). */
    @Column(name = "expired_quantity", nullable = false)
    private Long expiredQuantity;
}
