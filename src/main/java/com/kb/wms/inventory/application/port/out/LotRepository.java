package com.kb.wms.inventory.application.port.out;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.kb.wms.inventory.domain.entity.Lot;

/**
 * 로트 영속성 아웃바운드 포트.
 */
public interface LotRepository {

    Lot save(Lot lot);

    Optional<Lot> findById(Long lotId);

    /** SELECT ... FOR UPDATE. 상태를 바꾸는 흐름에서만 트랜잭션 안에서 호출한다. */
    Optional<Lot> findByIdForUpdate(Long lotId);

    /**
     * 여러 로트를 lot_id 오름차순으로 잠근다(교착 방지). 없는 ID는 결과에서 빠진다.
     * 할당·입고 반영이 로트 상태를 확인하기 전에 호출해, 상태 변경과 겹쳐도 최신 상태를 읽게 한다.
     */
    List<Lot> findAllByIdsForUpdate(Collection<Long> lotIds);

    /**
     * UNIQUE(sku_id, supplier_id, lot_number) 기준 조회 (로트 find-or-create).
     */
    Optional<Lot> findBySkuIdAndSupplierIdAndLotNumber(Long skuId, Long supplierId, String lotNumber);

    boolean existsById(Long lotId);
}
