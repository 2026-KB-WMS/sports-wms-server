package com.kb.wms.outbound.adapter.out.persistence;

import java.util.Collection;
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
import com.kb.wms.outbound.adapter.out.persistence.repository.OutboundQueryJpaRepository;
import com.kb.wms.outbound.adapter.out.persistence.repository.StockAllocationQueryJpaRepository;
import com.kb.wms.outbound.application.port.in.query.OutboundSearchCondition;
import com.kb.wms.outbound.application.port.in.query.StockAllocationSearchCondition;
import com.kb.wms.outbound.application.port.in.result.FefoStockCandidate;
import com.kb.wms.outbound.application.port.in.result.OutboundLineView;
import com.kb.wms.outbound.application.port.in.result.OutboundSummary;
import com.kb.wms.outbound.application.port.in.result.OutboundView;
import com.kb.wms.outbound.application.port.in.result.StockAllocationSummary;
import com.kb.wms.outbound.application.port.in.result.StockAllocationView;
import com.kb.wms.outbound.application.port.out.OutboundQueryRepository;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class OutboundQueryPersistenceAdapter implements OutboundQueryRepository {

    private final StockAllocationQueryJpaRepository allocationQueryRepository;
    private final OutboundQueryJpaRepository outboundQueryRepository;

    @Override
    public PageResult<StockAllocationSummary> searchAllocations(StockAllocationSearchCondition condition,
                                                                PageCondition page) {
        Pageable pageable = PageAdapter.toPageable(page);
        String keyword = SearchKeyword.normalize(condition.keyword());
        boolean scoped = condition.warehouseIds() != null;
        // 정렬이 배정 컬럼(a.*)뿐이고 검색어(SKU·로트 조인 필요)가 없으면 ID 먼저 뽑고 그 ID만 조인한다.
        if (keyword == null && pageable.getSort().stream().allMatch(o -> o.getProperty().startsWith("a."))) {
            boolean statusOnly = condition.storeOrderId() == null && condition.warehouseId() == null
                    && condition.skuId() == null && !scoped;
            Page<Long> idPage = statusOnly
                    ? allocationQueryRepository.searchIdsByStatus(
                            condition.status(), condition.allocatedFrom(), condition.allocatedTo(), pageable)
                    : allocationQueryRepository.searchIds(
                            condition.storeOrderId(), condition.warehouseId(), condition.skuId(), condition.status(),
                            condition.allocatedFrom(), condition.allocatedTo(), scoped, scopeIds(condition.warehouseIds()), pageable);
            return PageAdapter.toPageResult(inIdOrder(idPage, pageable,
                    allocationQueryRepository::findSummariesByIds, StockAllocationSummary::allocationId), page);
        }
        return PageAdapter.toPageResult(allocationQueryRepository.search(
                condition.storeOrderId(), condition.warehouseId(), condition.skuId(), condition.status(),
                keyword, condition.allocatedFrom(), condition.allocatedTo(), scoped, scopeIds(condition.warehouseIds()), pageable), page);
    }

    /** ID 페이지의 순서대로 상세 행을 맞춰 같은 총 개수의 페이지로 돌려준다. */
    private static <T> Page<T> inIdOrder(Page<Long> idPage, Pageable pageable,
                                         Function<List<Long>, List<T>> loader, Function<T, Long> idOf) {
        List<T> ordered = List.of();
        if (!idPage.isEmpty()) {
            Map<Long, T> byId = loader.apply(idPage.getContent()).stream()
                    .collect(Collectors.toMap(idOf, Function.identity()));
            ordered = idPage.getContent().stream().map(byId::get).toList();
        }
        return new PageImpl<>(ordered, pageable, idPage.getTotalElements());
    }

    @Override
    public List<StockAllocationSummary> findAllocationSummaries(Collection<Long> allocationIds) {
        if (allocationIds.isEmpty()) {
            return List.of();
        }
        return allocationQueryRepository.findSummariesByIds(allocationIds);
    }

    @Override
    public Optional<StockAllocationView> findAllocationView(Long allocationId) {
        return allocationQueryRepository.findView(allocationId);
    }

    @Override
    public Optional<Long> findActiveOutboundIdByAllocationId(Long allocationId) {
        return allocationQueryRepository.findActiveOutboundIds(allocationId).stream().findFirst();
    }

    @Override
    public PageResult<OutboundSummary> searchOutbounds(OutboundSearchCondition condition, PageCondition page) {
        Pageable pageable = PageAdapter.toPageable(page);
        String keyword = SearchKeyword.normalize(condition.keyword());
        boolean scoped = condition.warehouseIds() != null;
        // 정렬이 출고 컬럼(ob.*)뿐이면 ID 먼저 뽑고 그 ID만 집계한다. 지점명·창고명·항목 수 정렬은 기존 한 번에 조회.
        if (pageable.getSort().stream().allMatch(o -> o.getProperty().startsWith("ob."))) {
            Page<Long> idPage = outboundQueryRepository.searchIds(
                    condition.status(), condition.warehouseId(), condition.storeId(), condition.storeOrderId(),
                    keyword, condition.createdFrom(), condition.createdTo(),
                    scoped, scopeIds(condition.warehouseIds()), pageable);
            return PageAdapter.toPageResult(inIdOrder(idPage, pageable,
                    outboundQueryRepository::summariesByIds, OutboundSummary::outboundId), page);
        }
        return PageAdapter.toPageResult(outboundQueryRepository.search(
                condition.status(), condition.warehouseId(), condition.storeId(), condition.storeOrderId(),
                keyword, condition.createdFrom(), condition.createdTo(),
                scoped, scopeIds(condition.warehouseIds()), pageable), page);
    }

    /** JPQL의 IN에 빈 목록을 넘기지 않으려는 자리 값. 범위 조건을 쓰지 않거나 담당 창고가 없을 때 쓴다. */
    private static final List<Long> NO_WAREHOUSE = List.of(-1L);

    private static List<Long> scopeIds(List<Long> warehouseIds) {
        return warehouseIds == null || warehouseIds.isEmpty() ? NO_WAREHOUSE : warehouseIds;
    }

    @Override
    public Optional<OutboundView> findOutboundView(Long outboundId) {
        return outboundQueryRepository.findView(outboundId);
    }

    @Override
    public List<OutboundLineView> findOutboundLineViews(Long outboundId) {
        return outboundQueryRepository.findLineViews(outboundId);
    }

    @Override
    public List<FefoStockCandidate> findFefoCandidates(Long warehouseId, Collection<Long> skuIds) {
        if (skuIds.isEmpty()) {
            return List.of();
        }
        return allocationQueryRepository.findFefoCandidates(warehouseId, skuIds);
    }
}
