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
 * 구역×SKU 재고 합계(ADR-041). 조회 쿼리용 매핑이며, 쓰기는 {@code InventorySkuSummaryRecorder}가 SQL로 차이만 더한다.
 * 수량 기준은 SKU×창고 합계(ADR-036)와 같다. 재고가 0이 되어도 행은 남는다(조회는 보유 0 행을 뺀다).
 */
@Entity
@Immutable
@Table(name = "inventory_section_summary",
        uniqueConstraints = @UniqueConstraint(name = "uk_inventory_section_summary_section_sku",
                columnNames = {"section_id", "sku_id"}),
        indexes = {
                @Index(name = "idx_inventory_section_summary_total", columnList = "section_id, total_quantity, sku_id"),
                @Index(name = "idx_inventory_section_summary_sku", columnList = "sku_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InventorySectionSummaryJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "inventory_section_summary_id")
    private Long inventorySectionSummaryId;

    @Column(name = "section_id", nullable = false)
    private Long sectionId;

    @Column(name = "sku_id", nullable = false)
    private Long skuId;

    @Column(name = "total_quantity", nullable = false)
    private Long totalQuantity;

    @Column(name = "available_quantity", nullable = false)
    private Long availableQuantity;

    @Column(name = "allocated_quantity", nullable = false)
    private Long allocatedQuantity;

    @Column(name = "defective_quantity", nullable = false)
    private Long defectiveQuantity;
}
