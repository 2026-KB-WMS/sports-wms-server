package com.kb.wms.storeorder.adapter.out.persistence;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import org.springframework.stereotype.Component;

import com.kb.wms.common.paging.PageCondition;
import com.kb.wms.common.paging.PageResult;
import com.kb.wms.common.persistence.PageAdapter;
import com.kb.wms.common.persistence.SearchKeyword;
import com.kb.wms.storeorder.adapter.out.persistence.repository.StoreOrderJpaRepository;
import com.kb.wms.storeorder.adapter.out.persistence.repository.StoreOrderLineJpaRepository;
import com.kb.wms.storeorder.application.port.in.query.StoreOrderSearchCondition;
import com.kb.wms.storeorder.application.port.in.result.StoreOrderLineView;
import com.kb.wms.storeorder.application.port.in.result.StoreOrderSummary;
import com.kb.wms.storeorder.application.port.in.result.StoreOrderView;
import com.kb.wms.storeorder.application.port.out.StoreOrderQueryRepository;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class StoreOrderQueryPersistenceAdapter implements StoreOrderQueryRepository {

    private final StoreOrderJpaRepository storeOrderJpaRepository;
    private final StoreOrderLineJpaRepository storeOrderLineJpaRepository;

    @Override
    public PageResult<StoreOrderSummary> search(StoreOrderSearchCondition condition, PageCondition page) {
        Pageable pageable = PageAdapter.toPageable(page);
        String keyword = SearchKeyword.normalize(condition.keyword());
        boolean storeScoped = condition.storeIds() != null;
        boolean warehouseScoped = condition.warehouseIds() != null;
        // 정렬이 발주 컬럼(o.*)뿐이면 ID 먼저 뽑고 그 ID만 집계한다. 지점명·집계 정렬은 기존 한 번에 조회.
        if (pageable.getSort().stream().allMatch(o -> o.getProperty().startsWith("o."))) {
            Page<Long> idPage = storeOrderJpaRepository.searchIds(
                    condition.status(), condition.storeId(), condition.warehouseId(), keyword,
                    condition.requestedFrom(), condition.requestedTo(),
                    storeScoped, scopeIds(condition.storeIds()),
                    warehouseScoped, scopeIds(condition.warehouseIds()), pageable);
            List<StoreOrderSummary> ordered = List.of();
            if (!idPage.isEmpty()) {
                Map<Long, StoreOrderSummary> byId = storeOrderJpaRepository.summariesByIds(idPage.getContent()).stream()
                        .collect(Collectors.toMap(StoreOrderSummary::storeOrderId, Function.identity()));
                ordered = idPage.getContent().stream().map(byId::get).toList();
            }
            return PageAdapter.toPageResult(new PageImpl<>(ordered, pageable, idPage.getTotalElements()), page);
        }
        return PageAdapter.toPageResult(storeOrderJpaRepository.search(
                condition.status(), condition.storeId(), condition.warehouseId(), keyword,
                condition.requestedFrom(), condition.requestedTo(),
                storeScoped, scopeIds(condition.storeIds()),
                warehouseScoped, scopeIds(condition.warehouseIds()), pageable), page);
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
