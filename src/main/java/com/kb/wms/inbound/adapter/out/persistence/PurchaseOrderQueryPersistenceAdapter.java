package com.kb.wms.inbound.adapter.out.persistence;

import java.util.Collection;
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
import com.kb.wms.inbound.adapter.out.persistence.repository.PurchaseOrderJpaRepository;
import com.kb.wms.inbound.adapter.out.persistence.repository.PurchaseOrderLineJpaRepository;
import com.kb.wms.inbound.application.port.in.query.PurchaseOrderSearchCondition;
import com.kb.wms.inbound.application.port.in.result.PurchaseOrderLineView;
import com.kb.wms.inbound.application.port.in.result.PurchaseOrderSummary;
import com.kb.wms.inbound.application.port.in.result.PurchaseOrderSupplierView;
import com.kb.wms.inbound.application.port.in.result.PurchaseOrderView;
import com.kb.wms.inbound.application.port.out.PurchaseOrderQueryRepository;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class PurchaseOrderQueryPersistenceAdapter implements PurchaseOrderQueryRepository {

    private final PurchaseOrderJpaRepository purchaseOrderJpaRepository;
    private final PurchaseOrderLineJpaRepository purchaseOrderLineJpaRepository;
    private final EntityManager entityManager;

    /** JPQL의 IN에 빈 목록을 넘기지 않으려는 자리 값. 범위 조건을 쓰지 않거나 담당 창고가 없을 때 쓴다. */
    private static final List<Long> NO_WAREHOUSE = List.of(-1L);

    private static List<Long> scopeIds(List<Long> warehouseIds) {
        return warehouseIds == null || warehouseIds.isEmpty() ? NO_WAREHOUSE : warehouseIds;
    }

    @Override
    public CursorResult<PurchaseOrderSummary> search(PurchaseOrderSearchCondition condition, CursorCondition cursor) {
        // 1단계는 발주(+창고명 정렬이면 창고)만 읽어 ID를 고르고, 2단계는 그 발주의 항목만 집계한다(#423).
        // 항목 수·합계 정렬은 상관 하위 쿼리라 발주 전체를 항목과 묶지 않는다. 전체 건수는 세지 않는다.
        String keyword = SearchKeyword.normalize(condition.keyword());
        String properties = String.join(" ", cursor.orders().stream().map(SortOrder::property).toList());
        Map<String, Object> params = new HashMap<>();
        StringBuilder jpql = new StringBuilder("from PurchaseOrderJpaEntity po");
        if (properties.contains("w.")) {
            jpql.append(" join WarehouseJpaEntity w on w.warehouseId = po.warehouseId");
        }
        // 예전 목록처럼 항목이 없는 발주는 뺀다(2단계 집계가 항목 inner join이라 빈 자리가 생기지 않게).
        jpql.append(" where exists (select 1 from PurchaseOrderLineJpaEntity el"
                + " where el.purchaseOrderId = po.purchaseOrderId)");
        if (condition.status() != null) {
            jpql.append(" and po.status = :status");
            params.put("status", condition.status());
        }
        if (condition.warehouseId() != null) {
            jpql.append(" and po.warehouseId = :warehouseId");
            params.put("warehouseId", condition.warehouseId());
        }
        if (condition.warehouseIds() != null) {
            jpql.append(" and po.warehouseId in :warehouseIds");
            params.put("warehouseIds", scopeIds(condition.warehouseIds()));
        }
        if (condition.supplierId() != null) {
            jpql.append(" and exists (select 1 from PurchaseOrderLineJpaEntity sl"
                    + " where sl.purchaseOrderId = po.purchaseOrderId and sl.supplierId = :supplierId)");
            params.put("supplierId", condition.supplierId());
        }
        if (keyword != null) {
            jpql.append(" and lower(po.purchaseOrderNo) like lower(concat('%', :keyword, '%'))");
            params.put("keyword", keyword);
        }
        if (condition.createdFrom() != null) {
            jpql.append(" and po.createdAt >= :createdFrom");
            params.put("createdFrom", condition.createdFrom());
        }
        if (condition.createdTo() != null) {
            jpql.append(" and po.createdAt <= :createdTo");
            params.put("createdTo", condition.createdTo());
        }
        return KeysetPager.page(entityManager, "po.purchaseOrderId", jpql.toString(), params, cursor,
                purchaseOrderJpaRepository::summariesByIds, PurchaseOrderSummary::purchaseOrderId);
    }

    @Override
    public Optional<PurchaseOrderView> findView(Long purchaseOrderId) {
        return purchaseOrderJpaRepository.findView(purchaseOrderId);
    }

    @Override
    public List<PurchaseOrderLineView> findLineViews(Long purchaseOrderId) {
        return purchaseOrderLineJpaRepository.findLineViews(purchaseOrderId);
    }

    @Override
    public List<PurchaseOrderSupplierView> findSuppliers(Collection<Long> purchaseOrderIds) {
        return purchaseOrderIds.isEmpty()
                ? List.of()
                : purchaseOrderLineJpaRepository.findSuppliers(purchaseOrderIds);
    }
}
