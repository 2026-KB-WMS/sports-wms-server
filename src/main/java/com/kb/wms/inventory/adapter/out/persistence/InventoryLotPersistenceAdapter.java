package com.kb.wms.inventory.adapter.out.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.kb.wms.inventory.adapter.out.persistence.entity.InventoryLotJpaEntity;
import com.kb.wms.inventory.adapter.out.persistence.entity.LotJpaEntity;
import com.kb.wms.inventory.adapter.out.persistence.entity.LotWarehouseJpaEntity;
import com.kb.wms.inventory.adapter.out.persistence.repository.InventoryLotJpaRepository;
import com.kb.wms.inventory.adapter.out.persistence.repository.LotJpaRepository;
import com.kb.wms.inventory.adapter.out.persistence.repository.LotWarehouseJpaRepository;
import com.kb.wms.inventory.application.port.out.InventoryLotRepository;
import com.kb.wms.inventory.domain.entity.InventoryLot;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class InventoryLotPersistenceAdapter implements InventoryLotRepository {

    private final InventoryLotJpaRepository inventoryLotJpaRepository;
    private final LotJpaRepository lotJpaRepository;
    private final InventorySkuSummaryRecorder summaryRecorder;
    private final LotWarehouseJpaRepository lotWarehouseJpaRepository;

    /**
     * 저장 전후 수량 차이를 SKU×창고 합계(ADR-036)와 구역×SKU 합계(ADR-041)에 더한다.
     * 이전 값과 로트 상태는 영속성 컨텍스트의 엔티티에서 읽는다. 서비스가 로트와 재고 행을 잠금 조회로 읽어 두므로
     * 최신 커밋 값이다(ADR-006: 재고 행을 바꾸는 경로는 로트를 먼저 잠근다).
     * 새 행에는 정렬용 로트 유통기한을 함께 저장한다(ADR-037).
     */
    @Override
    public InventoryLot save(InventoryLot inventoryLot) {
        Long id = inventoryLot.getInventoryLotId();
        InventoryLotJpaEntity current = id == null ? null : inventoryLotJpaRepository.findById(id).orElse(null);
        long beforeOnHand = current == null ? 0 : current.getOnHandQuantity();
        long beforeAllocated = current == null ? 0 : current.getAllocatedQuantity();
        LotJpaEntity lot = lotJpaRepository.findById(inventoryLot.getLotId()).orElseThrow();

        InventoryLot saved = inventoryLotJpaRepository
                .save(InventoryLotJpaEntity.fromDomain(inventoryLot, lot.getExpiryDate())).toDomain();

        InventorySkuSummaryRecorder.Delta delta = InventorySkuSummaryRecorder
                .contribution(saved.getOnHandQuantity(), saved.getAllocatedQuantity(), saved.getQualityStatus(),
                        lot.getStatus())
                .minus(InventorySkuSummaryRecorder
                        .contribution(beforeOnHand, beforeAllocated, saved.getQualityStatus(), lot.getStatus()));
        summaryRecorder.add(lot.getSkuId(), saved.getSectionId(), delta, current == null);
        // 창고×로트 소속(ADR-038)은 그 창고에 이 로트의 재고 행이 처음 생길 때 넣는다. 재고 행을 만드는 입고는
        // 로트를 잠근 뒤 저장하므로(ADR-006) 같은 로트·창고 소속을 동시에 넣지 않는다.
        if (current == null) {
            Long warehouseId = inventoryLotJpaRepository.findWarehouseIdBySectionId(saved.getSectionId()).orElseThrow();
            if (!lotWarehouseJpaRepository.existsByWarehouseIdAndLotId(warehouseId, lot.getLotId())) {
                lotWarehouseJpaRepository.save(
                        LotWarehouseJpaEntity.of(warehouseId, lot.getLotId(), lot.getExpiryDate()));
            }
        }
        return saved;
    }

    @Override
    public Optional<InventoryLot> findById(Long inventoryLotId) {
        return inventoryLotJpaRepository.findById(inventoryLotId).map(InventoryLotJpaEntity::toDomain);
    }

    @Override
    public Optional<Long> findSectionIdById(Long inventoryLotId) {
        return inventoryLotJpaRepository.findSectionIdById(inventoryLotId);
    }

    @Override
    public List<Long> findSectionIdsByIds(Collection<Long> inventoryLotIds) {
        if (inventoryLotIds == null || inventoryLotIds.isEmpty()) {
            return List.of();
        }
        return inventoryLotJpaRepository.findSectionIdsByIds(inventoryLotIds);
    }

    @Override
    public List<Long> findLotIdsByIds(Collection<Long> inventoryLotIds) {
        if (inventoryLotIds == null || inventoryLotIds.isEmpty()) {
            return List.of();
        }
        return inventoryLotJpaRepository.findLotIdsByIds(inventoryLotIds);
    }

    @Override
    public Optional<InventoryLot> findByIdForUpdate(Long inventoryLotId) {
        return inventoryLotJpaRepository.findByIdForUpdate(inventoryLotId).map(InventoryLotJpaEntity::toDomain);
    }

    @Override
    public List<InventoryLot> findAllByIdsForUpdate(Collection<Long> inventoryLotIds) {
        if (inventoryLotIds == null || inventoryLotIds.isEmpty()) {
            return List.of();
        }
        return inventoryLotJpaRepository.findAllByIdInForUpdate(inventoryLotIds).stream()
                .map(InventoryLotJpaEntity::toDomain)
                .toList();
    }

    @Override
    public Optional<InventoryLot> findBySectionIdAndLotIdForUpdate(Long sectionId, Long lotId) {
        return inventoryLotJpaRepository.findBySectionIdAndLotIdForUpdate(sectionId, lotId)
                .map(InventoryLotJpaEntity::toDomain);
    }

    @Override
    public List<InventoryLot> findAllByLotIdForUpdate(Long lotId) {
        return inventoryLotJpaRepository.findAllByLotIdForUpdate(lotId).stream()
                .map(InventoryLotJpaEntity::toDomain)
                .toList();
    }

    @Override
    public boolean existsById(Long inventoryLotId) {
        return inventoryLotJpaRepository.existsById(inventoryLotId);
    }
}
