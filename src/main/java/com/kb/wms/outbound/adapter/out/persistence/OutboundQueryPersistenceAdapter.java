package com.kb.wms.outbound.adapter.out.persistence;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.CursorResult;
import com.kb.wms.common.paging.SortOrder;
import com.kb.wms.common.persistence.KeysetPager;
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

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class OutboundQueryPersistenceAdapter implements OutboundQueryRepository {

    private final StockAllocationQueryJpaRepository allocationQueryRepository;
    private final OutboundQueryJpaRepository outboundQueryRepository;

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * 커서 페이징(#425). 1단계는 배정 테이블에 창고·기간·상태를 걸고(배정의 창고, ADR-039), 발주·SKU 조건이나
     * 정렬·검색에 필요할 때만 발주 항목·발주·SKU·로트를 붙여 ID와 정렬 값을 읽는다. 2단계는 고른 ID만 상세 조인한다.
     * 전체 건수는 세지 않는다.
     */
    @Override
    public CursorResult<StockAllocationSummary> searchAllocations(StockAllocationSearchCondition condition,
                                                                  CursorCondition cursor) {
        String keyword = SearchKeyword.normalize(condition.keyword());
        String properties = String.join(" ", cursor.orders().stream().map(SortOrder::property).toList());
        boolean needLine = condition.storeOrderId() != null || condition.skuId() != null || keyword != null
                || properties.contains("o.") || properties.contains("k.");
        Map<String, Object> params = new HashMap<>();
        StringBuilder jpql = new StringBuilder("from StockAllocationJpaEntity a");
        if (needLine) {
            jpql.append(" join StoreOrderLineJpaEntity sl on sl.storeOrderLineId = a.storeOrderLineId");
        }
        if (condition.storeOrderId() != null || keyword != null || properties.contains("o.")) {
            jpql.append(" join StoreOrderJpaEntity o on o.storeOrderId = sl.storeOrderId");
        }
        if (keyword != null || properties.contains("k.")) {
            jpql.append(" join ProductSkuJpaEntity k on k.skuId = sl.skuId");
        }
        if (keyword != null) {
            jpql.append(" join InventoryLotJpaEntity il on il.inventoryLotId = a.inventoryLotId")
                    .append(" join LotJpaEntity lot on lot.lotId = il.lotId");
        }
        jpql.append(" where 1 = 1");
        if (condition.storeOrderId() != null) {
            jpql.append(" and o.storeOrderId = :storeOrderId");
            params.put("storeOrderId", condition.storeOrderId());
        }
        if (condition.warehouseId() != null) {
            jpql.append(" and a.warehouseId = :warehouseId");
            params.put("warehouseId", condition.warehouseId());
        }
        if (condition.warehouseIds() != null) {
            jpql.append(" and a.warehouseId in :warehouseIds");
            params.put("warehouseIds", scopeIds(condition.warehouseIds()));
        }
        if (condition.skuId() != null) {
            jpql.append(" and sl.skuId = :skuId");
            params.put("skuId", condition.skuId());
        }
        if (condition.status() != null) {
            jpql.append(" and a.status = :status");
            params.put("status", condition.status());
        }
        if (condition.allocatedFrom() != null) {
            jpql.append(" and a.allocatedAt >= :allocatedFrom");
            params.put("allocatedFrom", condition.allocatedFrom());
        }
        if (condition.allocatedTo() != null) {
            jpql.append(" and a.allocatedAt <= :allocatedTo");
            params.put("allocatedTo", condition.allocatedTo());
        }
        if (keyword != null) {
            jpql.append(" and (lower(o.orderNo) like lower(concat('%', :keyword, '%'))"
                    + " or lower(k.skuCode) like lower(concat('%', :keyword, '%'))"
                    + " or lower(lot.lotNumber) like lower(concat('%', :keyword, '%')))");
            params.put("keyword", keyword);
        }
        return KeysetPager.page(entityManager, "a.allocationId", jpql.toString(), params, cursor,
                allocationQueryRepository::findSummariesByIds, StockAllocationSummary::allocationId);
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

    /**
     * 커서 페이징(#411). 1단계는 출고와 발주(창고·지점 조건이 발주에 있다)에 정렬이 쓰는 테이블만 붙여
     * ID와 정렬 값을 읽고, 2단계는 고른 ID만 항목 수·지점명과 함께 읽는다. 전체 건수는 세지 않는다.
     */
    @Override
    public CursorResult<OutboundSummary> searchOutbounds(OutboundSearchCondition condition, CursorCondition cursor) {
        String keyword = SearchKeyword.normalize(condition.keyword());
        String properties = String.join(" ", cursor.orders().stream().map(SortOrder::property).toList());
        Map<String, Object> params = new HashMap<>();
        StringBuilder jpql = new StringBuilder(
                "from OutboundJpaEntity ob join StoreOrderJpaEntity o on o.storeOrderId = ob.storeOrderId");
        if (properties.contains("st.")) {
            jpql.append(" join StoreJpaEntity st on st.storeId = o.storeId");
        }
        if (properties.contains("w.")) {
            jpql.append(" left join WarehouseJpaEntity w on w.warehouseId = o.warehouseId");
        }
        jpql.append(" where 1 = 1");
        if (condition.status() != null) {
            jpql.append(" and ob.status = :status");
            params.put("status", condition.status());
        }
        if (condition.warehouseId() != null) {
            jpql.append(" and o.warehouseId = :warehouseId");
            params.put("warehouseId", condition.warehouseId());
        }
        if (condition.warehouseIds() != null) {
            jpql.append(" and o.warehouseId in :warehouseIds");
            params.put("warehouseIds", scopeIds(condition.warehouseIds()));
        }
        if (condition.storeId() != null) {
            jpql.append(" and o.storeId = :storeId");
            params.put("storeId", condition.storeId());
        }
        if (condition.storeOrderId() != null) {
            jpql.append(" and o.storeOrderId = :storeOrderId");
            params.put("storeOrderId", condition.storeOrderId());
        }
        if (keyword != null) {
            jpql.append(" and (lower(ob.outboundNo) like lower(concat('%', :keyword, '%'))"
                    + " or lower(o.orderNo) like lower(concat('%', :keyword, '%')))");
            params.put("keyword", keyword);
        }
        if (condition.createdFrom() != null) {
            jpql.append(" and ob.createdAt >= :createdFrom");
            params.put("createdFrom", condition.createdFrom());
        }
        if (condition.createdTo() != null) {
            jpql.append(" and ob.createdAt <= :createdTo");
            params.put("createdTo", condition.createdTo());
        }
        return KeysetPager.page(entityManager, "ob.outboundId", jpql.toString(), params, cursor,
                outboundQueryRepository::summariesByIds, OutboundSummary::outboundId);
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
