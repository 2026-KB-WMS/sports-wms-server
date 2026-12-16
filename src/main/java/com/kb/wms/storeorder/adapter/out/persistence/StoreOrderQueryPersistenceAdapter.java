package com.kb.wms.storeorder.adapter.out.persistence;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;


import org.springframework.stereotype.Component;

import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.CursorResult;
import com.kb.wms.common.paging.SortOrder;
import com.kb.wms.common.persistence.KeysetPager;
import com.kb.wms.common.persistence.SearchKeyword;
import com.kb.wms.storeorder.adapter.out.persistence.repository.StoreOrderJpaRepository;
import com.kb.wms.storeorder.adapter.out.persistence.repository.StoreOrderLineJpaRepository;
import com.kb.wms.storeorder.application.port.in.query.StoreOrderSearchCondition;
import com.kb.wms.storeorder.application.port.in.result.StoreOrderLineView;
import com.kb.wms.storeorder.application.port.in.result.StoreOrderSummary;
import com.kb.wms.storeorder.application.port.in.result.StoreOrderView;
import com.kb.wms.storeorder.application.port.out.StoreOrderQueryRepository;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class StoreOrderQueryPersistenceAdapter implements StoreOrderQueryRepository {

    private final StoreOrderJpaRepository storeOrderJpaRepository;
    private final StoreOrderLineJpaRepository storeOrderLineJpaRepository;
    private final EntityManager entityManager;

    @Override
    public CursorResult<StoreOrderSummary> search(StoreOrderSearchCondition condition, CursorCondition cursor) {
        // 1단계는 정렬·필터에 필요한 테이블만 조인해 발주 ID를 고르고, 2단계는 그 발주의 항목만 집계한다(#421).
        // 항목 수·합계 정렬은 상관 하위 쿼리라 발주 전체를 항목과 묶지 않는다. 전체 건수는 세지 않는다.
        String keyword = SearchKeyword.normalize(condition.keyword());
        String properties = String.join(" ", cursor.orders().stream().map(SortOrder::property).toList());
        Map<String, Object> params = new HashMap<>();
        StringBuilder jpql = new StringBuilder("from StoreOrderJpaEntity o");
        if (keyword != null || properties.contains("s.")) {
            jpql.append(" join StoreJpaEntity s on s.storeId = o.storeId");
        }
        if (properties.contains("w.")) {
            jpql.append(" left join WarehouseJpaEntity w on w.warehouseId = o.warehouseId");
        }
        jpql.append(" where 1 = 1");
        if (condition.status() != null) {
            jpql.append(" and o.status = :status");
            params.put("status", condition.status());
        }
        if (condition.storeId() != null) {
            jpql.append(" and o.storeId = :storeId");
            params.put("storeId", condition.storeId());
        }
        if (condition.warehouseId() != null) {
            jpql.append(" and o.warehouseId = :warehouseId");
            params.put("warehouseId", condition.warehouseId());
        }
        if (condition.storeIds() != null) {
            jpql.append(" and o.storeId in :storeIds");
            params.put("storeIds", scopeIds(condition.storeIds()));
        }
        if (condition.warehouseIds() != null) {
            jpql.append(" and o.warehouseId in :warehouseIds");
            params.put("warehouseIds", scopeIds(condition.warehouseIds()));
        }
        if (keyword != null) {
            jpql.append(" and (lower(o.orderNo) like lower(concat('%', :keyword, '%'))"
                    + " or lower(s.name) like lower(concat('%', :keyword, '%')))");
            params.put("keyword", keyword);
        }
        if (condition.requestedFrom() != null) {
            jpql.append(" and o.requestedAt >= :requestedFrom");
            params.put("requestedFrom", condition.requestedFrom());
        }
        if (condition.requestedTo() != null) {
            jpql.append(" and o.requestedAt <= :requestedTo");
            params.put("requestedTo", condition.requestedTo());
        }
        return KeysetPager.page(entityManager, "o.storeOrderId", jpql.toString(), params, cursor,
                storeOrderJpaRepository::summariesByIds, StoreOrderSummary::storeOrderId);
    }

    /** JPQL의 IN에 빈 목록을 넘기지 않으려는 자리 값. 범위 조건을 쓰지 않거나 담당 범위가 비었을 때 쓴다. */
    private static final List<Long> NO_ID = List.of(-1L);

    private static List<Long> scopeIds(List<Long> ids) {
        return ids == null || ids.isEmpty() ? NO_ID : ids;
    }

    @Override
    public Optional<StoreOrderView> findView(Long storeOrderId) {
        return storeOrderJpaRepository.findView(storeOrderId);
    }

    @Override
    public List<StoreOrderLineView> findLineViews(Long storeOrderId) {
        return storeOrderLineJpaRepository.findLineViews(storeOrderId);
    }
}
