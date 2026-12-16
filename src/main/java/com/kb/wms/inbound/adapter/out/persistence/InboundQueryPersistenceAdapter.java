package com.kb.wms.inbound.adapter.out.persistence;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.CursorResult;
import com.kb.wms.common.paging.SortOrder;
import com.kb.wms.common.persistence.KeysetPager;
import com.kb.wms.common.persistence.SearchKeyword;
import com.kb.wms.inbound.adapter.out.persistence.repository.InboundJpaRepository;
import com.kb.wms.inbound.adapter.out.persistence.repository.InboundLineJpaRepository;
import com.kb.wms.inbound.application.port.in.query.InboundSearchCondition;
import com.kb.wms.inbound.application.port.in.query.SectionCandidateCondition;
import com.kb.wms.inbound.application.port.in.result.InboundLineView;
import com.kb.wms.inbound.application.port.in.result.InboundSummary;
import com.kb.wms.inbound.application.port.in.result.InboundView;
import com.kb.wms.inbound.application.port.in.result.SectionCandidate;
import com.kb.wms.inbound.application.port.out.InboundQueryRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class InboundQueryPersistenceAdapter implements InboundQueryRepository {

    private final InboundJpaRepository inboundJpaRepository;
    private final InboundLineJpaRepository inboundLineJpaRepository;

    @PersistenceContext
    private EntityManager entityManager;

    /** JPQL의 IN에 빈 목록을 넘기지 않으려는 자리 값. 범위 조건을 쓰지 않거나 담당 창고가 없을 때 쓴다. */
    private static final List<Long> NO_WAREHOUSE = List.of(-1L);

    private static List<Long> scopeIds(List<Long> warehouseIds) {
        return warehouseIds == null || warehouseIds.isEmpty() ? NO_WAREHOUSE : warehouseIds;
    }

    /**
     * 커서 페이징(#409). 1단계는 입고 테이블에 정렬·필터가 쓰는 테이블만 붙여 ID와 정렬 값을 읽는다.
     * 예전에는 기간 안 입고를 모두 발주·공급처·항목과 조인하고 집계한 뒤 50건을 잘라 중규모 89일 범위가 0.28초였다.
     * 2단계는 고른 ID만 요약을 읽는다. 전체 건수는 세지 않는다.
     */
    @Override
    public CursorResult<InboundSummary> search(InboundSearchCondition condition, CursorCondition cursor) {
        String keyword = SearchKeyword.normalize(condition.keyword());
        String properties = String.join(" ", cursor.orders().stream().map(SortOrder::property).toList());
        Map<String, Object> params = new HashMap<>();
        StringBuilder jpql = new StringBuilder("from InboundJpaEntity i");
        if (keyword != null) {
            jpql.append(" join PurchaseOrderJpaEntity po on po.purchaseOrderId = i.purchaseOrderId");
        }
        if (properties.contains("w.")) {
            jpql.append(" join WarehouseJpaEntity w on w.warehouseId = i.warehouseId");
        }
        jpql.append(" where 1 = 1");
        if (condition.status() != null) {
            jpql.append(" and i.status = :status");
            params.put("status", condition.status());
        }
        if (condition.warehouseId() != null) {
            jpql.append(" and i.warehouseId = :warehouseId");
            params.put("warehouseId", condition.warehouseId());
        }
        if (condition.warehouseIds() != null) {
            jpql.append(" and i.warehouseId in :warehouseIds");
            params.put("warehouseIds", scopeIds(condition.warehouseIds()));
        }
        if (condition.purchaseOrderId() != null) {
            jpql.append(" and i.purchaseOrderId = :purchaseOrderId");
            params.put("purchaseOrderId", condition.purchaseOrderId());
        }
        if (condition.supplierOrderId() != null) {
            jpql.append(" and i.supplierOrderId = :supplierOrderId");
            params.put("supplierOrderId", condition.supplierOrderId());
        }
        if (keyword != null) {
            jpql.append(" and (lower(i.inboundNo) like lower(concat('%', :keyword, '%'))"
                    + " or lower(po.purchaseOrderNo) like lower(concat('%', :keyword, '%')))");
            params.put("keyword", keyword);
        }
        if (condition.arrivedFrom() != null) {
            jpql.append(" and i.arrivedAt >= :arrivedFrom");
            params.put("arrivedFrom", condition.arrivedFrom());
        }
        if (condition.arrivedTo() != null) {
            jpql.append(" and i.arrivedAt <= :arrivedTo");
            params.put("arrivedTo", condition.arrivedTo());
        }
        return KeysetPager.page(entityManager, "i.inboundId", jpql.toString(), params, cursor,
                inboundJpaRepository::findSummariesByIds, InboundSummary::inboundId);
    }

    @Override
    public Optional<InboundView> findView(Long inboundId) {
        return inboundJpaRepository.findView(inboundId);
    }

    @Override
    public List<InboundLineView> findLineViews(Long inboundId) {
        return inboundLineJpaRepository.findLineViews(inboundId);
    }

    @Override
    public List<SectionCandidate> findAssignableSections(Long warehouseId, SectionCandidateCondition condition) {
        return inboundJpaRepository.findAssignableSections(
                warehouseId, condition.requiredQuantity(), SearchKeyword.normalize(condition.keyword()));
    }

    @Override
    public List<SectionCandidate> findDefectSections(Long warehouseId, SectionCandidateCondition condition) {
        return inboundJpaRepository.findDefectSections(
                warehouseId, condition.requiredQuantity(), SearchKeyword.normalize(condition.keyword()));
    }
}
