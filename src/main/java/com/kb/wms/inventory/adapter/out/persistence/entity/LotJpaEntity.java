package com.kb.wms.inventory.adapter.out.persistence.entity;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.kb.wms.common.persistence.BaseTimeEntity;
import com.kb.wms.inventory.domain.entity.Lot;
import com.kb.wms.inventory.domain.enums.LotStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "lot",
        uniqueConstraints = @UniqueConstraint(name = "uk_lot_sku_supplier_number",
                columnNames = {"sku_id", "supplier_id", "lot_number"}),
        indexes = @Index(name = "idx_lot_expiry_sort", columnList = "expiry_sort_date, lot_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LotJpaEntity extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "lot_id")
    private Long lotId;

    @Column(name = "sku_id", nullable = false)
    private Long skuId;

    @Column(name = "supplier_id", nullable = false)
    private Long supplierId;

    @Column(name = "lot_number", nullable = false, length = 100)
    private String lotNumber;

    @Column(name = "manufactured_date")
    private LocalDate manufacturedDate;

    @Column(name = "expiry_date")
    private LocalDate expiryDate;

    /**
     * 유통기한의 정렬용 복사본(ADR-037). 없으면 9999-12-31로 둬 오름차순에서 맨 뒤에 온다. 로트 유통기한은 바뀌지 않으므로
     * 행을 만들 때 한 번만 쓰고 갱신하지 않는다. 로트 목록의 유통기한 정렬이 이 값과 로트 ID 인덱스를 읽는다(#413).
     */
    @Column(name = "expiry_sort_date", nullable = false, updatable = false)
    private LocalDate expirySortDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private LotStatus status;

    @Column(name = "unit_cost", nullable = false, precision = 18, scale = 2)
    private BigDecimal unitCost;

    @Builder
    private LotJpaEntity(Long lotId, Long skuId, Long supplierId, String lotNumber, LocalDate manufacturedDate,
                         LocalDate expiryDate, LotStatus status, BigDecimal unitCost) {
        this.lotId = lotId;
        this.skuId = skuId;
        this.supplierId = supplierId;
        this.lotNumber = lotNumber;
        this.manufacturedDate = manufacturedDate;
        this.expiryDate = expiryDate;
        this.expirySortDate = expiryDate == null ? InventoryLotJpaEntity.NO_EXPIRY : expiryDate;
        this.status = status;
        this.unitCost = unitCost;
    }

    public static LotJpaEntity fromDomain(Lot lot) {
        return LotJpaEntity.builder()
                .lotId(lot.getLotId())
                .skuId(lot.getSkuId())
                .supplierId(lot.getSupplierId())
                .lotNumber(lot.getLotNumber())
                .manufacturedDate(lot.getManufacturedDate())
                .expiryDate(lot.getExpiryDate())
                .status(lot.getStatus())
                .unitCost(lot.getUnitCost())
                .build();
    }

    public Lot toDomain() {
        return Lot.builder()
                .lotId(lotId)
                .skuId(skuId)
                .supplierId(supplierId)
                .lotNumber(lotNumber)
                .manufacturedDate(manufacturedDate)
                .expiryDate(expiryDate)
                .status(status)
                .unitCost(unitCost)
                .createdAt(getCreatedAt())
                .updatedAt(getUpdatedAt())
                .build();
    }
}
