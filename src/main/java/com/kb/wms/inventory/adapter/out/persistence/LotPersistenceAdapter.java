package com.kb.wms.inventory.adapter.out.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.kb.wms.inventory.adapter.out.persistence.entity.InventoryLotJpaEntity;
import com.kb.wms.inventory.adapter.out.persistence.entity.LotJpaEntity;
import com.kb.wms.inventory.adapter.out.persistence.repository.InventoryLotJpaRepository;
import com.kb.wms.inventory.adapter.out.persistence.repository.LotJpaRepository;
import com.kb.wms.inventory.application.port.out.LotRepository;
import com.kb.wms.inventory.domain.entity.Lot;
import com.kb.wms.inventory.domain.enums.LotStatus;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class LotPersistenceAdapter implements LotRepository {

    private final LotJpaRepository lotJpaRepository;
    private final InventoryLotJpaRepository inventoryLotJpaRepository;
    private final InventorySkuSummaryRecorder summaryRecorder;

    /**
     * 로트 상태가 바뀌면 그 로트 재고 행마다 이전 상태와 새 상태의 기여분 차이를 SKU×창고 합계(ADR-036, ADR-043)와
     * 구역×SKU 합계(ADR-041)에 더한다. 가용 ↔ 비가용이면 가용이, 상태가 바뀌면 정상·격리·폐기·만료 분류가 옮겨 간다.
     * 이전 상태와 재고 행은 영속성 컨텍스트의 엔티티에서 읽는다. 로트 상태 변경은 로트와 재고 행을 모두 잠가 둔다.
     */
    @Override
    public Lot save(Lot lot) {
        LotStatus before = lot.getLotId() == null ? null : lotJpaRepository.findById(lot.getLotId())
                .map(LotJpaEntity::getStatus).orElse(null);

        Lot saved = lotJpaRepository.save(LotJpaEntity.fromDomain(lot)).toDomain();

        if (before != null && before != saved.getStatus()) {
            for (InventoryLotJpaEntity row : inventoryLotJpaRepository.findAllByLotId(saved.getLotId())) {
                InventorySkuSummaryRecorder.Delta delta = InventorySkuSummaryRecorder
                        .contribution(row.getOnHandQuantity(), row.getAllocatedQuantity(), row.getQualityStatus(),
                                saved.getStatus())
                        .minus(InventorySkuSummaryRecorder.contribution(row.getOnHandQuantity(),
                                row.getAllocatedQuantity(), row.getQualityStatus(), before));
                summaryRecorder.add(saved.getSkuId(),
                        inventoryLotJpaRepository.findWarehouseIdBySectionId(row.getSectionId()).orElseThrow(),
                        row.getSectionId(), delta, false);
            }
        }
        return saved;
    }

    @Override
    public Optional<Lot> findById(Long lotId) {
        return lotJpaRepository.findById(lotId).map(LotJpaEntity::toDomain);
    }

    @Override
    public Optional<Lot> findByIdForUpdate(Long lotId) {
        return lotJpaRepository.findByIdForUpdate(lotId).map(LotJpaEntity::toDomain);
    }

    @Override
    public List<Lot> findAllByIdsForUpdate(Collection<Long> lotIds) {
        if (lotIds == null || lotIds.isEmpty()) {
            return List.of();
        }
        return lotJpaRepository.findAllByIdInForUpdate(lotIds).stream().map(LotJpaEntity::toDomain).toList();
    }

    @Override
    public Optional<Lot> findBySkuIdAndSupplierIdAndLotNumber(Long skuId, Long supplierId, String lotNumber) {
        return lotJpaRepository.findBySkuIdAndSupplierIdAndLotNumber(skuId, supplierId, lotNumber)
                .map(LotJpaEntity::toDomain);
    }

    @Override
    public boolean existsById(Long lotId) {
        return lotJpaRepository.existsById(lotId);
    }
}
