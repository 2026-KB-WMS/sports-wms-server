package com.kb.wms.inventory.adapter.out.persistence.entity;

import java.time.LocalDate;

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
 * 창고×로트 소속(ADR-038). 그 창고에 재고 행이 한 번이라도 생긴 로트이며, 재고 행을 처음 만들 때 넣고 고치지 않는다.
 */
@Entity
@Immutable
@Table(name = "lot_warehouse",
        uniqueConstraints = @UniqueConstraint(name = "uk_lot_warehouse_warehouse_lot",
                columnNames = {"warehouse_id", "lot_id"}),
        indexes = @Index(name = "idx_lot_warehouse_expiry_sort",
                columnList = "warehouse_id, lot_expiry_sort_date, lot_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LotWarehouseJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "lot_warehouse_id")
    private Long lotWarehouseId;

    @Column(name = "warehouse_id", nullable = false)
    private Long warehouseId;

    @Column(name = "lot_id", nullable = false)
    private Long lotId;

    /** 로트 유통기한의 정렬용 복사본(ADR-037과 같은 전제). 없으면 9999-12-31. */
    @Column(name = "lot_expiry_sort_date", nullable = false)
    private LocalDate lotExpirySortDate;

    public static LotWarehouseJpaEntity of(Long warehouseId, Long lotId, LocalDate lotExpiryDate) {
        LotWarehouseJpaEntity entity = new LotWarehouseJpaEntity();
        entity.warehouseId = warehouseId;
        entity.lotId = lotId;
        entity.lotExpirySortDate = lotExpiryDate == null ? InventoryLotJpaEntity.NO_EXPIRY : lotExpiryDate;
        return entity;
    }
}
