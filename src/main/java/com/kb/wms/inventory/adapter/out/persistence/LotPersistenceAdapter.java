package com.kb.wms.inventory.adapter.out.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.kb.wms.inventory.adapter.out.persistence.entity.LotJpaEntity;
import com.kb.wms.inventory.adapter.out.persistence.repository.LotJpaRepository;
import com.kb.wms.inventory.application.port.out.LotRepository;
import com.kb.wms.inventory.domain.entity.Lot;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class LotPersistenceAdapter implements LotRepository {

    private final LotJpaRepository lotJpaRepository;

    @Override
    public Lot save(Lot lot) {
        return lotJpaRepository.save(LotJpaEntity.fromDomain(lot)).toDomain();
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
