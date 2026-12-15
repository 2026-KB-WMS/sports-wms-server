package com.kb.wms.inventory.adapter.out.persistence.entity;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.kb.wms.common.persistence.BaseTimeEntity;
import com.kb.wms.inventory.domain.entity.InventoryLot;
import com.kb.wms.inventory.domain.enums.QualityStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "inventory_lot",
        uniqueConstraints = @UniqueConstraint(name = "uk_inventory_lot_section_lot", columnNames = {"section_id", "lot_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InventoryLotJpaEntity extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "inventory_lot_id")
    private Long inventoryLotId;

    @Column(name = "section_id", nullable = false)
    private Long sectionId;

    @Column(name = "lot_id", nullable = false)
    private Long lotId;

    @Column(name = "on_hand_quantity", nullable = false)
    private Long onHandQuantity;

    @Column(name = "allocated_quantity", nullable = false)
    private Long allocatedQuantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "quality_status", nullable = false, length = 20)
    private QualityStatus qualityStatus;

    @Column(name = "last_counted_at")
    private LocalDateTime lastCountedAt;

    /**
     * 로트 유통기한을 복사한 정렬용 값(ADR-037). 유통기한이 없으면 {@link #NO_EXPIRY}로 둬 오름차순에서 맨 뒤에 온다.
     * 로트 유통기한은 바뀌지 않으므로 행을 만들 때 한 번만 쓰고 갱신하지 않는다. 화면의 유통기한은 로트에서 읽는다.
     */
    @Column(name = "lot_expiry_sort_date", nullable = false, updatable = false)
    private LocalDate lotExpirySortDate;

    public static final LocalDate NO_EXPIRY = LocalDate.of(9999, 12, 31);

    @Builder
    private InventoryLotJpaEntity(Long inventoryLotId, Long sectionId, Long lotId, Long onHandQuantity,
                                  Long allocatedQuantity, QualityStatus qualityStatus, LocalDateTime lastCountedAt,
                                  LocalDate lotExpirySortDate) {
        this.inventoryLotId = inventoryLotId;
        this.sectionId = sectionId;
        this.lotId = lotId;
        this.onHandQuantity = onHandQuantity;
        this.allocatedQuantity = allocatedQuantity;
        this.qualityStatus = qualityStatus;
        this.lastCountedAt = lastCountedAt;
        this.lotExpirySortDate = lotExpirySortDate == null ? NO_EXPIRY : lotExpirySortDate;
    }

    /** 유통기한이 없으면(null) 정렬 맨 뒤 값으로 저장한다. */
    public static InventoryLotJpaEntity fromDomain(InventoryLot inventoryLot, LocalDate lotExpiryDate) {
        return InventoryLotJpaEntity.builder()
                .inventoryLotId(inventoryLot.getInventoryLotId())
                .sectionId(inventoryLot.getSectionId())
                .lotId(inventoryLot.getLotId())
                .onHandQuantity(inventoryLot.getOnHandQuantity())
                .allocatedQuantity(inventoryLot.getAllocatedQuantity())
                .qualityStatus(inventoryLot.getQualityStatus())
                .lastCountedAt(inventoryLot.getLastCountedAt())
                .lotExpirySortDate(lotExpiryDate)
                .build();
    }

    public InventoryLot toDomain() {
        return InventoryLot.builder()
                .inventoryLotId(inventoryLotId)
                .sectionId(sectionId)
                .lotId(lotId)
                .onHandQuantity(onHandQuantity)
                .allocatedQuantity(allocatedQuantity)
                .qualityStatus(qualityStatus)
                .lastCountedAt(lastCountedAt)
                .createdAt(getCreatedAt())
                .updatedAt(getUpdatedAt())
                .build();
    }
}
