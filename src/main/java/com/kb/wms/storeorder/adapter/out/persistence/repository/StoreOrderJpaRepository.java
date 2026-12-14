package com.kb.wms.storeorder.adapter.out.persistence.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.kb.wms.storeorder.adapter.out.persistence.entity.StoreOrderJpaEntity;
import com.kb.wms.storeorder.application.port.in.result.StoreOrderSummary;
import com.kb.wms.storeorder.application.port.in.result.StoreOrderView;
import com.kb.wms.storeorder.domain.enums.StoreOrderStatus;

import jakarta.persistence.LockModeType;

public interface StoreOrderJpaRepository extends JpaRepository<StoreOrderJpaEntity, Long> {

    boolean existsByOrderNo(String orderNo);

    boolean existsByStoreIdAndStatusIn(Long storeId, Collection<StoreOrderStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from StoreOrderJpaEntity o where o.storeOrderId = :storeOrderId")
    Optional<StoreOrderJpaEntity> findByIdForUpdate(@Param("storeOrderId") Long storeOrderId);

    /**
     * 발주는 항목이 1개 이상이므로 항목과 inner join해 항목 수·금액 합계·부족 항목 수를 집계한다.
     * 창고는 배정 전에는 null이므로 left join이다. 금액은 저장하지 않고 요청 수량 × 공급 단가로 계산한다.
     */
    @Query(value = """
            select new com.kb.wms.storeorder.application.port.in.result.StoreOrderSummary(
                o.storeOrderId, o.orderNo, o.storeId, s.name, o.warehouseId, w.name,
                o.status, o.requestedAt, o.requestedDeliveryAt, count(l),
                sum(l.requestedQuantity * l.requestedUnitSupplyPrice),
                sum(case when l.shippedQuantity < l.requestedQuantity then 1L else 0L end))
            from StoreOrderJpaEntity o
            join StoreJpaEntity s on s.storeId = o.storeId
            left join WarehouseJpaEntity w on w.warehouseId = o.warehouseId
            join StoreOrderLineJpaEntity l on l.storeOrderId = o.storeOrderId
            where (:status is null or o.status = :status)
              and (:storeId is null or o.storeId = :storeId)
              and (:warehouseId is null or o.warehouseId = :warehouseId)
              and (:storeScoped = false or o.storeId in :storeIds)
              and (:warehouseScoped = false or o.warehouseId in :warehouseIds)
              and (:keyword is null
                   or lower(o.orderNo) like lower(concat('%', :keyword, '%'))
                   or lower(s.name) like lower(concat('%', :keyword, '%')))
              and (:requestedFrom is null or o.requestedAt >= :requestedFrom)
              and (:requestedTo is null or o.requestedAt <= :requestedTo)
            group by o.storeOrderId, o.orderNo, o.storeId, s.name, o.warehouseId, w.name,
                     o.status, o.requestedAt, o.requestedDeliveryAt
            """,
            countQuery = """
            select count(distinct o.storeOrderId)
            from StoreOrderJpaEntity o
            join StoreJpaEntity s on s.storeId = o.storeId
            join StoreOrderLineJpaEntity l on l.storeOrderId = o.storeOrderId
            where (:status is null or o.status = :status)
              and (:storeId is null or o.storeId = :storeId)
              and (:warehouseId is null or o.warehouseId = :warehouseId)
              and (:storeScoped = false or o.storeId in :storeIds)
              and (:warehouseScoped = false or o.warehouseId in :warehouseIds)
              and (:keyword is null
                   or lower(o.orderNo) like lower(concat('%', :keyword, '%'))
                   or lower(s.name) like lower(concat('%', :keyword, '%')))
              and (:requestedFrom is null or o.requestedAt >= :requestedFrom)
              and (:requestedTo is null or o.requestedAt <= :requestedTo)
            """)
    Page<StoreOrderSummary> search(@Param("status") StoreOrderStatus status,
                                   @Param("storeId") Long storeId,
                                   @Param("warehouseId") Long warehouseId,
                                   @Param("keyword") String keyword,
                                   @Param("requestedFrom") LocalDateTime requestedFrom,
                                   @Param("requestedTo") LocalDateTime requestedTo,
                                   @Param("storeScoped") boolean storeScoped,
                                   @Param("storeIds") Collection<Long> storeIds,
                                   @Param("warehouseScoped") boolean warehouseScoped,
                                   @Param("warehouseIds") Collection<Long> warehouseIds,
                                   Pageable pageable);

    /**
     * 목록 1단계: 발주 ID만 뽑는다. 항목 집계 없이 발주 테이블(+지점)만 읽어 정렬·LIMIT을 끝낸다.
     * 발주는 항목이 1개 이상이라 항목 inner join이 행을 줄이지 않으므로 총 개수도 같다. 정렬은 {@code o.*}일 때만 쓴다.
     */
    @Query("""
            select o.storeOrderId
            from StoreOrderJpaEntity o
            join StoreJpaEntity s on s.storeId = o.storeId
            where (:status is null or o.status = :status)
              and (:storeId is null or o.storeId = :storeId)
              and (:warehouseId is null or o.warehouseId = :warehouseId)
              and (:storeScoped = false or o.storeId in :storeIds)
              and (:warehouseScoped = false or o.warehouseId in :warehouseIds)
              and (:keyword is null
                   or lower(o.orderNo) like lower(concat('%', :keyword, '%'))
                   or lower(s.name) like lower(concat('%', :keyword, '%')))
              and (:requestedFrom is null or o.requestedAt >= :requestedFrom)
              and (:requestedTo is null or o.requestedAt <= :requestedTo)
            """)
    Page<Long> searchIds(@Param("status") StoreOrderStatus status,
                         @Param("storeId") Long storeId,
                         @Param("warehouseId") Long warehouseId,
                         @Param("keyword") String keyword,
                         @Param("requestedFrom") LocalDateTime requestedFrom,
                         @Param("requestedTo") LocalDateTime requestedTo,
                         @Param("storeScoped") boolean storeScoped,
                         @Param("storeIds") Collection<Long> storeIds,
                         @Param("warehouseScoped") boolean warehouseScoped,
                         @Param("warehouseIds") Collection<Long> warehouseIds,
                         Pageable pageable);

    /** 목록 2단계: 뽑아 둔 발주 ID의 항목만 집계한다. 순서는 호출한 쪽이 ID 순서대로 맞춘다. */
    @Query("""
            select new com.kb.wms.storeorder.application.port.in.result.StoreOrderSummary(
                o.storeOrderId, o.orderNo, o.storeId, s.name, o.warehouseId, w.name,
                o.status, o.requestedAt, o.requestedDeliveryAt, count(l),
                sum(l.requestedQuantity * l.requestedUnitSupplyPrice),
                sum(case when l.shippedQuantity < l.requestedQuantity then 1L else 0L end))
            from StoreOrderJpaEntity o
            join StoreJpaEntity s on s.storeId = o.storeId
            left join WarehouseJpaEntity w on w.warehouseId = o.warehouseId
            join StoreOrderLineJpaEntity l on l.storeOrderId = o.storeOrderId
            where o.storeOrderId in :ids
            group by o.storeOrderId, o.orderNo, o.storeId, s.name, o.warehouseId, w.name,
                     o.status, o.requestedAt, o.requestedDeliveryAt
            """)
    List<StoreOrderSummary> summariesByIds(@Param("ids") Collection<Long> ids);

    @Query("""
            select new com.kb.wms.storeorder.application.port.in.result.StoreOrderView(
                o.storeOrderId, o.orderNo, o.storeId, s.name, o.warehouseId, w.name,
                o.status, o.requestedAt, o.requestedDeliveryAt, o.note, count(l),
                sum(l.requestedQuantity * l.requestedUnitSupplyPrice),
                sum(case when l.shippedQuantity < l.requestedQuantity then 1L else 0L end),
                o.createdBy, cu.name, o.createdAt, o.updatedAt)
            from StoreOrderJpaEntity o
            join StoreJpaEntity s on s.storeId = o.storeId
            left join WarehouseJpaEntity w on w.warehouseId = o.warehouseId
            join StoreOrderLineJpaEntity l on l.storeOrderId = o.storeOrderId
            left join UserJpaEntity cu on cu.userId = o.createdBy
            where o.storeOrderId = :storeOrderId
            group by o.storeOrderId, o.orderNo, o.storeId, s.name, o.warehouseId, w.name,
                     o.status, o.requestedAt, o.requestedDeliveryAt, o.note, o.createdBy, cu.name,
                     o.createdAt, o.updatedAt
            """)
    Optional<StoreOrderView> findView(@Param("storeOrderId") Long storeOrderId);
}
