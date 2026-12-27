package com.kb.wms.inventory.adapter.out.persistence;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.CursorResult;
import com.kb.wms.common.paging.SortDirection;
import com.kb.wms.common.paging.SortOrder;
import com.kb.wms.common.persistence.Keyset;
import com.kb.wms.common.persistence.KeysetPager;
import com.kb.wms.common.persistence.PageAdapter;
import com.kb.wms.inventory.adapter.out.persistence.repository.InventoryLotJpaRepository;
import com.kb.wms.inventory.adapter.out.persistence.repository.InventoryLowStockJpaRepository;
import com.kb.wms.inventory.adapter.out.persistence.repository.InventorySkuSummaryJpaRepository;
import com.kb.wms.inventory.adapter.out.persistence.repository.InventoryTransactionJpaRepository;
import com.kb.wms.inventory.adapter.out.persistence.repository.LotJpaRepository;
import com.kb.wms.inventory.application.port.in.query.InventoryLotSearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventorySearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventorySectionSearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventoryTransactionSearchCondition;
import com.kb.wms.inventory.application.port.in.query.LotSearchCondition;
import com.kb.wms.inventory.application.port.in.query.LowStockSearchCondition;
import com.kb.wms.inventory.application.port.in.result.InventoryDetail;
import com.kb.wms.inventory.application.port.in.result.InventoryLotView;
import com.kb.wms.inventory.application.port.in.result.InventorySectionSummary;
import com.kb.wms.inventory.application.port.in.result.InventorySkuSummary;
import com.kb.wms.inventory.application.port.in.result.InventoryTransactionView;
import com.kb.wms.inventory.application.port.in.result.LotInboundView;
import com.kb.wms.inventory.application.port.in.result.LotSummary;
import com.kb.wms.inventory.application.port.in.result.LowStockItem;
import com.kb.wms.inventory.application.port.out.InventoryQueryRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class InventoryQueryPersistenceAdapter implements InventoryQueryRepository {

    private final InventoryLotJpaRepository inventoryLotJpaRepository;
    private final InventorySkuSummaryJpaRepository inventorySkuSummaryJpaRepository;
    private final InventoryLowStockJpaRepository inventoryLowStockJpaRepository;
    private final InventoryTransactionJpaRepository inventoryTransactionJpaRepository;
    private final LotJpaRepository lotJpaRepository;

    @PersistenceContext
    private EntityManager entityManager;

    /** 재고 행의 정렬용 로트 유통기한(ADR-037). 없으면 9999-12-31이라 오름차순이면 임박순에 없는 행이 뒤로 간다. */
    private static final String EXPIRY_NULLS_LAST = "il.lotExpirySortDate";

    @Override
    public CursorResult<InventorySkuSummary> findSkuSummaries(InventorySearchCondition condition, CursorCondition cursor) {
        // SKU×창고 합계(ADR-036)에서 SKU를 정렬순으로 먼저 고르고 그 SKU의 합계만 읽는다. 전체 건수는 세지 않는다(#417).
        String keyword = keyword(condition.keyword());
        Map<String, Object> params = new HashMap<>();
        Function<List<Long>, List<InventorySkuSummary>> loader = ids -> inventorySkuSummaryJpaRepository
                .findSkuSummariesByIds(ids, condition.warehouseId(), scoped(condition.warehouseIds()),
                        scopeIds(condition.warehouseIds()));
        if (cursor.orders().stream().allMatch(o -> o.property().startsWith("s."))) {
            // SKU 컬럼 정렬: 재고가 있는 SKU를 SKU 테이블 순서로 고른다(인덱스 순서로 앞 몇 건에서 멈춘다).
            StringBuilder jpql = new StringBuilder("from ProductSkuJpaEntity s where 1 = 1");
            if (condition.skuId() != null) {
                jpql.append(" and s.skuId = :skuId");
                params.put("skuId", condition.skuId());
            }
            if (keyword != null) {
                jpql.append(" and (lower(s.skuCode) like lower(concat('%', :keyword, '%'))"
                        + " or lower(s.name) like lower(concat('%', :keyword, '%')))");
                params.put("keyword", keyword);
            }
            jpql.append(" and exists (select 1 from InventorySkuSummaryJpaEntity x where x.skuId = s.skuId")
                    .append(summaryWarehouseFilter(condition, params)).append(")");
            return KeysetPager.page(entityManager, "s.skuId", jpql.toString(), params, cursor, loader,
                    InventorySkuSummary::skuId);
        }
        // 수량 합계 정렬: 합계 행을 SKU별로 묶어 정렬한다. 합계 값은 묶은 뒤에 나오므로 커서 조건은 having에 붙는다.
        // 동점 정렬 s.skuId는 합계 행의 x.skuId로 바꿔 SKU 테이블을 조인하지 않는다.
        CursorCondition bySummary = new CursorCondition(cursor.size(), cursor.orders().stream()
                .map(o -> o.property().equals("s.skuId") ? new SortOrder(o.field(), "x.skuId", o.direction()) : o)
                .toList(), cursor.after(), cursor.backward());
        StringBuilder jpql = new StringBuilder("from InventorySkuSummaryJpaEntity x where 1 = 1");
        if (condition.skuId() != null) {
            jpql.append(" and x.skuId = :skuId");
            params.put("skuId", condition.skuId());
        }
        jpql.append(summaryWarehouseFilter(condition, params));
        if (keyword != null) {
            jpql.append(" and x.skuId in (select s.skuId from ProductSkuJpaEntity s"
                    + " where lower(s.skuCode) like lower(concat('%', :keyword, '%'))"
                    + " or lower(s.name) like lower(concat('%', :keyword, '%')))");
            params.put("keyword", keyword);
        }
        jpql.append(" group by x.skuId having 1 = 1");
        return KeysetPager.page(entityManager, "x.skuId", jpql.toString(), params, bySummary, loader,
                InventorySkuSummary::skuId);
    }

    /** 합계 행({@code x})의 창고 조건. 창고 필터와 담당 창고 범위를 함께 건다. */
    private static String summaryWarehouseFilter(InventorySearchCondition condition, Map<String, Object> params) {
        StringBuilder where = new StringBuilder();
        if (condition.warehouseId() != null) {
            where.append(" and x.warehouseId = :warehouseId");
            params.put("warehouseId", condition.warehouseId());
        }
        if (scoped(condition.warehouseIds())) {
            where.append(" and x.warehouseId in :warehouseIds");
            params.put("warehouseIds", scopeIds(condition.warehouseIds()));
        }
        return where.toString();
    }

    @Override
    public CursorResult<InventorySectionSummary> findSectionSummaries(InventorySectionSearchCondition condition,
                                                                      CursorCondition cursor) {
        Long sectionId = condition.sectionId();
        if (sectionId == null) {
            throw new IllegalArgumentException("구역별 재고는 구역 하나로 좁혀 조회한다(sectionId 필수)");
        }
        // 구역이 하나라 한 SKU가 한 행이다. 구역×SKU 합계(ADR-041)에서 보유가 있는 행만 정렬순으로 골라 SKU ID를 정하고,
        // 2단계는 그 SKU의 합계 행만 읽는다. 재고 행을 합산하지 않으므로 수량 정렬도 컬럼 정렬이다.
        String keyword = keyword(condition.keyword());
        String properties = String.join(" ", cursor.orders().stream().map(SortOrder::property).toList());
        Map<String, Object> params = new HashMap<>();
        params.put("sectionId", sectionId);
        StringBuilder jpql = new StringBuilder("from InventorySectionSummaryJpaEntity x"
                + " join ProductSkuJpaEntity s on s.skuId = x.skuId"
                + " join WarehouseSectionJpaEntity ws on ws.sectionId = x.sectionId");
        if (properties.contains("w.")) {
            jpql.append(" join WarehouseJpaEntity w on w.warehouseId = ws.warehouseId");
        }
        if (condition.categoryId() != null || properties.contains("c.")) {
            jpql.append(" join ProductJpaEntity p on p.productId = s.productId"
                    + " join CategoryJpaEntity c on c.categoryId = p.categoryId");
        }
        jpql.append(" where x.sectionId = :sectionId and x.totalQuantity > 0");
        if (condition.warehouseId() != null) {
            jpql.append(" and ws.warehouseId = :warehouseId");
            params.put("warehouseId", condition.warehouseId());
        }
        if (scoped(condition.warehouseIds())) {
            jpql.append(" and ws.warehouseId in :warehouseIds");
            params.put("warehouseIds", scopeIds(condition.warehouseIds()));
        }
        if (condition.categoryId() != null) {
            jpql.append(" and c.categoryId = :categoryId");
            params.put("categoryId", condition.categoryId());
        }
        if (condition.skuId() != null) {
            jpql.append(" and s.skuId = :skuId");
            params.put("skuId", condition.skuId());
        }
        if (keyword != null) {
            jpql.append(" and (lower(s.skuCode) like lower(concat('%', :keyword, '%'))"
                    + " or lower(s.name) like lower(concat('%', :keyword, '%')))");
            params.put("keyword", keyword);
        }
        return KeysetPager.page(entityManager, "s.skuId", jpql.toString(), params, cursor,
                ids -> inventoryLotJpaRepository.findSectionSummariesBySkuIds(sectionId, ids),
                InventorySectionSummary::skuId);
    }

    @Override
    public CursorResult<InventoryLotView> findLotViews(InventoryLotSearchCondition condition, CursorCondition cursor) {
        List<Object[]> rows = lotViewKeys(condition, cursor);
        boolean more = rows.size() > cursor.size();
        List<Object[]> page = new ArrayList<>(rows.subList(0, Math.min(rows.size(), cursor.size())));
        if (cursor.backward()) {
            Collections.reverse(page);
        }
        List<Long> ids = page.stream().map(r -> (Long) r[0]).toList();
        Map<Long, InventoryLotView> byId = ids.isEmpty() ? Map.of()
                : inventoryLotJpaRepository.findLotViewsByIds(ids).stream()
                        .collect(Collectors.toMap(InventoryLotView::inventoryLotId, Function.identity()));
        List<InventoryLotView> items = ids.stream().map(byId::get).toList();
        List<List<Object>> keys = page.stream().map(r -> Arrays.asList(r).subList(1, r.length)).toList();
        return CursorResult.of(items, keys, more, cursor);
    }

    /**
     * 1단계: 정렬 기준이 있는 테이블만 조인해 기준 행 뒤의 재고 ID와 정렬 값을 {@code size + 1}건 읽는다.
     * 전체 건수는 세지 않는다(ADR-032 개정, #407). 네 테이블을 다 조인하고 정렬하면 SKU·구역 코드 정렬이 1.6초,
     * 필요한 테이블만 조인하면 0.4~0.7초다.
     * SKU 조건은 로트와 조인해서 건다. {@code lot_id in (하위 쿼리)}로 걸면 유통기한 인덱스를 처음부터 끝까지(40만 행)
     * 훑으며 SKU를 확인해 결과가 8건이어도 1.3초가 걸렸고, 조인하면 그 SKU의 로트에서 시작해 8ms다.
     */
    private List<Object[]> lotViewKeys(InventoryLotSearchCondition condition, CursorCondition cursor) {
        String properties = cursor.orders().stream().map(SortOrder::property).collect(Collectors.joining(" "));
        boolean joinSku = LOT_VIEW_SKU_ALIAS.matcher(properties).find();
        boolean joinLot = joinSku || condition.skuId() != null || LOT_VIEW_LOT_ALIAS.matcher(properties).find();
        boolean joinSection = LOT_VIEW_SECTION_ALIAS.matcher(properties).find();
        Map<String, Object> params = new HashMap<>();
        StringBuilder jpql = new StringBuilder("select il.inventoryLotId, ").append(Keyset.selectList(cursor))
                .append(" from InventoryLotJpaEntity il");
        if (joinLot) {
            jpql.append(" join LotJpaEntity l on l.lotId = il.lotId");
        }
        if (joinSku) {
            jpql.append(" join ProductSkuJpaEntity s on s.skuId = l.skuId");
        }
        if (joinSection) {
            jpql.append(" join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId");
        }
        jpql.append(" where 1 = 1");
        if (condition.skuId() != null) {
            jpql.append(" and l.skuId = :skuId");
            params.put("skuId", condition.skuId());
        }
        if (condition.warehouseId() != null) {
            jpql.append(" and il.sectionId in (select ws2.sectionId from WarehouseSectionJpaEntity ws2"
                    + " where ws2.warehouseId = :warehouseId)");
            params.put("warehouseId", condition.warehouseId());
        }
        if (scoped(condition.warehouseIds())) {
            jpql.append(" and il.sectionId in (select ws3.sectionId from WarehouseSectionJpaEntity ws3"
                    + " where ws3.warehouseId in :warehouseIds)");
            params.put("warehouseIds", scopeIds(condition.warehouseIds()));
        }
        if (condition.sectionId() != null) {
            jpql.append(" and il.sectionId = :sectionId");
            params.put("sectionId", condition.sectionId());
        }
        if (condition.lotId() != null) {
            jpql.append(" and il.lotId = :lotId");
            params.put("lotId", condition.lotId());
        }
        if (condition.expiringBefore() != null) {
            jpql.append(" and il.lotExpirySortDate <= :expiringBefore");
            params.put("expiringBefore", condition.expiringBefore());
        }
        if (condition.qualityStatus() != null) {
            jpql.append(" and il.qualityStatus = :qualityStatus");
            params.put("qualityStatus", condition.qualityStatus());
        }
        if (!Boolean.TRUE.equals(condition.includeEmpty())) {
            jpql.append(" and il.onHandQuantity > 0");
        }
        jpql.append(Keyset.predicate(cursor, params)).append(Keyset.orderBy(cursor));
        TypedQuery<Object[]> query = entityManager.createQuery(jpql.toString(), Object[].class)
                .setMaxResults(cursor.size() + 1);
        params.forEach(query::setParameter);
        return query.getResultList();
    }

    /** 로트별 재고 정렬 경로에 나오는 별칭. {@code il.}과 헷갈리지 않게 앞이 단어 문자가 아닌 경우만 본다. */
    private static final Pattern LOT_VIEW_LOT_ALIAS = Pattern.compile("(?<![\\w.])l\\.");
    private static final Pattern LOT_VIEW_SKU_ALIAS = Pattern.compile("(?<![\\w.])s\\.");
    private static final Pattern LOT_VIEW_SECTION_ALIAS = Pattern.compile("(?<![\\w.])ws\\.");

    /** 로트 목록의 유통기한 정렬식. LotController의 정렬 규칙과 같아야 창고×로트 소속 경로를 탄다. */
    private static final String LOT_EXPIRY_SORT = "l.expirySortDate";

    @Override
    public List<InventoryLotView> findLotViews(InventoryLotSearchCondition condition) {
        return lotViewPage(condition, PageAdapter.unpaged(
                new SortOrder("expiryDate", EXPIRY_NULLS_LAST, SortDirection.ASC),
                new SortOrder("inventoryLotId", "il.inventoryLotId", SortDirection.ASC))).getContent();
    }

    private Page<InventoryLotView> lotViewPage(InventoryLotSearchCondition condition, Pageable pageable) {
        return inventoryLotJpaRepository.findLotViews(
                condition.skuId(), condition.warehouseId(), condition.sectionId(), condition.lotId(),
                condition.expiringBefore(), condition.qualityStatus(),
                Boolean.TRUE.equals(condition.includeEmpty()),
                scoped(condition.warehouseIds()), scopeIds(condition.warehouseIds()), pageable);
    }

    @Override
    public Optional<InventoryDetail> findDetail(Long inventoryLotId) {
        return inventoryLotJpaRepository.findDetail(inventoryLotId);
    }

    @Override
    public CursorResult<LowStockItem> findLowStock(LowStockSearchCondition condition, CursorCondition cursor) {
        // 부족 행만 읽는다(ADR-040). 창고 하나의 부족 행은 수천 건이라 SKU를 조인해 정렬해도 싸다.
        Map<String, Object> params = new HashMap<>();
        StringBuilder jpql = new StringBuilder(
                "from InventoryLowStockJpaEntity ls join ProductSkuJpaEntity s on s.skuId = ls.skuId where 1 = 1");
        if (condition.warehouseId() != null) {
            jpql.append(" and ls.warehouseId = :warehouseId");
            params.put("warehouseId", condition.warehouseId());
        }
        if (scoped(condition.warehouseIds())) {
            jpql.append(" and ls.warehouseId in :warehouseIds");
            params.put("warehouseIds", scopeIds(condition.warehouseIds()));
        }
        String keyword = keyword(condition.keyword());
        if (keyword != null) {
            jpql.append(" and (lower(s.skuCode) like lower(concat('%', :keyword, '%'))"
                    + " or lower(s.name) like lower(concat('%', :keyword, '%')))");
            params.put("keyword", keyword);
        }
        return KeysetPager.page(entityManager, "s.skuId", jpql.toString(), params, cursor,
                ids -> inventoryLowStockJpaRepository.findItems(condition.warehouseId(), ids), LowStockItem::skuId);
    }

    /**
     * 재고 이력 커서 페이징(#442). 전체 건수는 세지 않는다. 정렬에 필요한 테이블만 조인해 이력 ID를 고른다.
     * SKU·로트 조건은 재고 행과 조인해 먼저 좁힌다. 기간 없이도 부를 수 있어, {@code created_at} 인덱스부터 훑으면
     * SKU 조건이 140초 걸렸다. 반대로 창고·구역 조건은 이력마다 값을 확인하는 스칼라 하위 쿼리로 걸어
     * {@code created_at} 인덱스 순서로 앞 몇 건에서 멈추게 한다. {@code in (하위 쿼리)}나 조인으로 걸면 MySQL이 창고의
     * 재고 행 전체에서 시작해 창고 조건이 43초 걸렸다.
     */
    @Override
    public CursorResult<InventoryTransactionView> findTransactions(InventoryTransactionSearchCondition condition,
                                                                   CursorCondition cursor) {
        List<String> properties = cursor.orders().stream().map(SortOrder::property).toList();
        boolean joinSku = properties.stream().anyMatch(p -> p.startsWith("s."));
        boolean joinLot = joinSku || condition.skuId() != null
                || properties.stream().anyMatch(p -> p.startsWith("l."));
        boolean joinSection = properties.stream().anyMatch(p -> p.startsWith("ws."));
        Map<String, Object> params = new HashMap<>();
        StringBuilder jpql = new StringBuilder("from InventoryTransactionJpaEntity t");
        if (joinLot || joinSection || condition.lotId() != null) {
            jpql.append(" join InventoryLotJpaEntity il on il.inventoryLotId = t.inventoryLotId");
        }
        if (joinLot) {
            jpql.append(" join LotJpaEntity l on l.lotId = il.lotId");
        }
        if (joinSku) {
            jpql.append(" join ProductSkuJpaEntity s on s.skuId = l.skuId");
        }
        if (joinSection) {
            jpql.append(" join WarehouseSectionJpaEntity ws on ws.sectionId = il.sectionId");
        }
        jpql.append(" where 1 = 1");
        and(jpql, params, "t.inventoryLotId = :inventoryLotId", "inventoryLotId", condition.inventoryLotId());
        and(jpql, params, "l.skuId = :skuId", "skuId", condition.skuId());
        and(jpql, params, "il.lotId = :lotId", "lotId", condition.lotId());
        and(jpql, params, "(select il1.sectionId from InventoryLotJpaEntity il1"
                + " where il1.inventoryLotId = t.inventoryLotId) = :sectionId", "sectionId", condition.sectionId());
        and(jpql, params, "(select ws2.warehouseId from InventoryLotJpaEntity il2"
                + " join WarehouseSectionJpaEntity ws2 on ws2.sectionId = il2.sectionId"
                + " where il2.inventoryLotId = t.inventoryLotId) = :warehouseId", "warehouseId", condition.warehouseId());
        and(jpql, params, "(select ws3.warehouseId from InventoryLotJpaEntity il3"
                + " join WarehouseSectionJpaEntity ws3 on ws3.sectionId = il3.sectionId"
                + " where il3.inventoryLotId = t.inventoryLotId) in :warehouseIds", "warehouseIds",
                scoped(condition.warehouseIds()) ? scopeIds(condition.warehouseIds()) : null);
        and(jpql, params, "t.transactionType = :transactionType", "transactionType", condition.transactionType());
        and(jpql, params, "t.referenceType = :referenceType", "referenceType", condition.referenceType());
        and(jpql, params, "t.referenceId = :referenceId", "referenceId", condition.referenceId());
        and(jpql, params, "t.createdAt >= :createdFrom", "createdFrom", condition.createdFrom());
        and(jpql, params, "t.createdAt <= :createdTo", "createdTo", condition.createdTo());
        return KeysetPager.page(entityManager, "t.transactionId", jpql.toString(), params, cursor,
                inventoryTransactionJpaRepository::findViewsByIds, InventoryTransactionView::transactionId);
    }

    /** 값이 있을 때만 조건과 파라미터를 붙인다. */
    private static void and(StringBuilder jpql, Map<String, Object> params, String predicate, String name, Object value) {
        if (value != null) {
            jpql.append(" and ").append(predicate);
            params.put(name, value);
        }
    }

    @Override
    public List<InventoryTransactionView> findTransactions(InventoryTransactionSearchCondition condition) {
        return transactionPage(condition, PageAdapter.unpaged(
                new SortOrder("createdAt", "t.createdAt", SortDirection.DESC),
                new SortOrder("transactionId", "t.transactionId", SortDirection.DESC))).getContent();
    }

    private Page<InventoryTransactionView> transactionPage(InventoryTransactionSearchCondition condition,
                                                           Pageable pageable) {
        return inventoryTransactionJpaRepository.findViews(
                condition.inventoryLotId(), condition.warehouseId(), scoped(condition.warehouseIds()),
                scopeIds(condition.warehouseIds()), condition.sectionId(), condition.skuId(),
                condition.lotId(), condition.transactionType(), condition.referenceType(), condition.referenceId(),
                condition.createdFrom(), condition.createdTo(), pageable);
    }

    /**
     * 로트 목록 커서 페이징(#413). 창고 하나 범위(창고 관리자)의 유통기한 정렬은 창고×로트 소속의 (창고, 정렬용 유통기한,
     * 로트) 인덱스를 앞에서부터 읽고 멈춘다(ADR-038). 정렬용 유통기한·로트 ID는 로트의 값과 같아 커서를 그대로 쓴다.
     * 그 밖은 로트만 읽어 ID를 고른다. SKU 코드·공급처명 정렬은 제공하지 않는다(#398). 전체 건수는 세지 않는다.
     */
    @Override
    public CursorResult<LotSummary> findLots(LotSearchCondition condition, CursorCondition cursor) {
        String keyword = keyword(condition.keyword());
        List<Long> scopeIds = scopeIds(condition.warehouseIds());
        Map<String, Object> params = new HashMap<>();
        boolean byExpiry = cursor.orders().stream()
                .allMatch(o -> o.property().equals(LOT_EXPIRY_SORT) || o.property().equals("l.lotId"));
        if (scoped(condition.warehouseIds()) && scopeIds.size() == 1 && byExpiry) {
            StringBuilder jpql = new StringBuilder("from LotWarehouseJpaEntity lw where lw.warehouseId = :warehouseId");
            params.put("warehouseId", scopeIds.get(0));
            if (condition.expiringBefore() != null) {
                jpql.append(" and lw.lotExpirySortDate <= :expiringBefore");
                params.put("expiringBefore", condition.expiringBefore());
            }
            if (condition.skuId() != null || condition.supplierId() != null || keyword != null) {
                jpql.append(" and lw.lotId in (select l.lotId from LotJpaEntity l where 1 = 1")
                        .append(lotColumnFilter(condition, keyword, params)).append(")");
            }
            CursorCondition onWarehouseLot = new CursorCondition(cursor.size(), cursor.orders().stream()
                    .map(o -> new SortOrder(o.field(),
                            o.property().equals(LOT_EXPIRY_SORT) ? "lw.lotExpirySortDate" : "lw.lotId", o.direction()))
                    .toList(), cursor.after(), cursor.backward());
            return KeysetPager.page(entityManager, "lw.lotId", jpql.toString(), params, onWarehouseLot,
                    lotJpaRepository::findSummariesByIds, LotSummary::lotId);
        }
        StringBuilder jpql = new StringBuilder("from LotJpaEntity l where 1 = 1")
                .append(lotColumnFilter(condition, keyword, params));
        if (condition.expiringBefore() != null) {
            jpql.append(" and l.expiryDate <= :expiringBefore");
            params.put("expiringBefore", condition.expiringBefore());
        }
        if (scoped(condition.warehouseIds())) {
            jpql.append(" and l.lotId in (select lw.lotId from LotWarehouseJpaEntity lw where lw.warehouseId in :warehouseIds)");
            params.put("warehouseIds", scopeIds);
        }
        return KeysetPager.page(entityManager, "l.lotId", jpql.toString(), params, cursor,
                lotJpaRepository::findSummariesByIds, LotSummary::lotId);
    }

    /** 로트 컬럼 조건(SKU·공급처·로트 번호 키워드). */
    private static String lotColumnFilter(LotSearchCondition condition, String keyword, Map<String, Object> params) {
        StringBuilder where = new StringBuilder();
        if (condition.skuId() != null) {
            where.append(" and l.skuId = :skuId");
            params.put("skuId", condition.skuId());
        }
        if (condition.supplierId() != null) {
            where.append(" and l.supplierId = :supplierId");
            params.put("supplierId", condition.supplierId());
        }
        if (keyword != null) {
            where.append(" and lower(l.lotNumber) like lower(concat('%', :keyword, '%'))");
            params.put("keyword", keyword);
        }
        return where.toString();
    }

    @Override
    public Optional<LotSummary> findLot(Long lotId, List<Long> warehouseIds) {
        return lotJpaRepository.findSummaries(lotId, null, null, null, null, scoped(warehouseIds), scopeIds(warehouseIds),
                Pageable.unpaged()).stream().findFirst();
    }

    @Override
    public Optional<Long> findWarehouseIdOfSection(Long sectionId) {
        return inventoryLotJpaRepository.findWarehouseIdBySectionId(sectionId);
    }

    @Override
    public Optional<LotSummary> findLot(Long lotId) {
        return lotJpaRepository.findSummaries(lotId, null, null, null, null, false, NO_WAREHOUSE, Pageable.unpaged())
                .stream().findFirst();
    }

    @Override
    public List<LotInboundView> findLotInbounds(Long lotId) {
        return lotJpaRepository.findInbounds(lotId);
    }

    @Override
    public List<InventoryLotView> findAllocatableStocks(Long warehouseId, Long skuId) {
        return inventoryLotJpaRepository.findAllocatableStocks(warehouseId, skuId);
    }

    @Override
    public boolean existsStockInSection(Long sectionId) {
        return inventoryLotJpaRepository.existsStockInSection(sectionId);
    }

    @Override
    public boolean existsStockInWarehouse(Long warehouseId) {
        return inventoryLotJpaRepository.existsStockInWarehouse(warehouseId);
    }

    @Override
    public boolean existsSku(Long skuId) {
        return inventoryLotJpaRepository.existsSkuId(skuId);
    }

    @Override
    public boolean existsWarehouse(Long warehouseId) {
        return inventoryLotJpaRepository.existsWarehouseId(warehouseId);
    }

    @Override
    public boolean existsSection(Long sectionId) {
        return inventoryLotJpaRepository.existsSectionId(sectionId);
    }

    @Override
    public boolean existsCategory(Long categoryId) {
        return inventoryLotJpaRepository.existsCategoryId(categoryId);
    }

    @Override
    public boolean existsSupplier(Long supplierId) {
        return inventoryLotJpaRepository.existsSupplierId(supplierId);
    }

    /** JPQL의 IN에 빈 목록을 넘기지 않으려는 자리 값. 범위 조건을 쓰지 않을 때(scoped=false)나 담당 창고가 없을 때 쓴다. */
    static final List<Long> NO_WAREHOUSE = List.of(-1L);

    private static boolean scoped(List<Long> warehouseIds) {
        return warehouseIds != null;
    }

    private static List<Long> scopeIds(List<Long> warehouseIds) {
        return warehouseIds == null || warehouseIds.isEmpty() ? NO_WAREHOUSE : warehouseIds;
    }

    /** 빈 문자열·공백 검색어는 조건 없음으로 본다. */
    private static String keyword(String keyword) {
        return StringUtils.hasText(keyword) ? keyword.trim() : null;
    }
}
