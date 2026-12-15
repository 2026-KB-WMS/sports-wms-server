package com.kb.wms.inventory.adapter.out.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.kb.wms.inventory.adapter.out.persistence.entity.LotWarehouseJpaEntity;

public interface LotWarehouseJpaRepository extends JpaRepository<LotWarehouseJpaEntity, Long> {

    boolean existsByWarehouseIdAndLotId(Long warehouseId, Long lotId);
}
