package com.kb.wms.inventory.adapter.out.persistence;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.kb.wms.common.paging.PageCondition;
import com.kb.wms.common.paging.PageResult;
import com.kb.wms.common.paging.SortDirection;
import com.kb.wms.common.paging.SortOrder;
import com.kb.wms.common.persistence.PageAdapter;
import com.kb.wms.inventory.adapter.out.persistence.repository.InventoryLotJpaRepository;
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

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class InventoryQueryPersistenceAdapter implements InventoryQueryRepository {

    private final InventoryLotJpaRepository inventoryLotJpaRepository;
    private final InventorySkuSummaryJpaRepository inventorySkuSummaryJpaRepository;
    private final InventoryTransactionJpaRepository inventoryTransactionJpaRepository;
    private final LotJpaRepository lotJpaRepository;

    /** 재고 행의 정렬용 로트 유통기한(ADR-037). 없으면 9999-12-31이라 오름차순이면 임박순에 없는 행이 뒤로 간다. */
    private static final String EXPIRY_NULLS_LAST = "il.lotExpirySortDate";

    @Override
    public PageResult<InventorySkuSummary> findSkuSummaries(InventorySearchCondition condition, PageCondition page) {
        Pageable pageable = PageAdapter.toPageable(page);
        boolean scoped = scoped(condition.warehouseIds());
        // SKU×창고 합계(ADR-036)에서 SKU를 정렬순으로 먼저 고르고 그 SKU의 합계만 읽는다. 정렬 기준은 하나라
        // SKU 컬럼(s.*) 정렬이면 SKU 테이블 순서로, 아니면 수량 합계 정렬(동점 정렬 s.skuId)로 합계 행만으로 고른다.
        if (pageable.getSort().stream().allMatch(o -> o.getProperty().startsWith("s."))) {
            return PageAdapter.toPageResult(skuSummariesOf(inventorySkuSummaryJpaRepository.findSkuIdsBySkuColumns(
                    condition.skuId(), condition.warehouseId(), scoped, scopeIds(condition.warehouseIds()),
                    keyword(condition.keyword()), pageable), condition, pageable), page);
        }
        Pageable bySummarySkuId = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                Sort.by(pageable.getSort().stream()
                        .map(o -> o.getProperty().equals("s.skuId") ? o.withProperty("x.skuId") : o)
                        .toList()));
        return PageAdapter.toPageResult(skuSummariesOf(inventorySkuSummaryJpaRepository.findSkuIdsByQuantity(
                condition.skuId(), condition.warehouseId(), scoped, scopeIds(condition.warehouseIds()),
                keyword(condition.keyword()), bySummarySkuId), condition, pageable), page);
    }

    /** 2단계: 뽑아 둔 SKU의 합계를 읽어 1단계 순서대로 채운다. */
    private Page<InventorySkuSummary> skuSummariesOf(Page<Long> idPage, InventorySearchCondition condition,
                                                     Pageable pageable) {
        List<InventorySkuSummary> ordered = List.of();
        if (!idPage.isEmpty()) {
            Map<Long, InventorySkuSummary> byId = inventorySkuSummaryJpaRepository.findSkuSummariesByIds(
                    idPage.getContent(), condition.warehouseId(), scoped(condition.warehouseIds()),
                    scopeIds(condition.warehouseIds()))
                    .stream().collect(Collectors.toMap(InventorySkuSummary::skuId, Function.identity()));
            ordered = idPage.getContent().stream().map(byId::get).toList();
        }
        return new PageImpl<>(ordered, pageable, idPage.getTotalElements());
    }

    @Override
    public PageResult<InventorySectionSummary> findSectionSummaries(InventorySectionSearchCondition condition,
                                                                    PageCondition page) {
        return PageAdapter.toPageResult(inventoryLotJpaRepository.findSectionSummaries(
                condition.warehouseId(), condition.sectionId(), condition.categoryId(), condition.skuId(),
                scoped(condition.warehouseIds()), scopeIds(condition.warehouseIds()), keyword(condition.keyword()),
                PageAdapter.toPageable(page)), page);
    }

    @Override
    public PageResult<InventoryLotView> findLotViews(InventoryLotSearchCondition condition, PageCondition page) {
        Pageable pageable = PageAdapter.toPageable(page);
        return PageAdapter.toPageResult(lotViewPageByIds(condition, pageable), page);
    }

    /**
     * 1단계: 정렬 기준은 하나(+ 동점 정렬 il.inventoryLotId)라, 그 기준이 있는 테이블만 조인해 ID를 뽑는다.
     * 네 테이블을 다 조인하고 정렬하면 SKU·구역 코드 정렬이 1.6초, 필요한 테이블만 조인하면 0.4~0.7초다.
     */
    private Page<Long> lotViewIds(InventoryLotSearchCondition condition, Pageable pageable) {
        Long skuId = condition.skuId();
        Long warehouseId = condition.warehouseId();
        Long sectionId = condition.sectionId();
        Long lotId = condition.lotId();
        boolean includeEmpty = Boolean.TRUE.equals(condition.includeEmpty());
        boolean scoped = scoped(condition.warehouseIds());
        List<Long> scopeIds = scopeIds(condition.warehouseIds());
        if (sortsOn(pageable, "s.")) {
            return inventoryLotJpaRepository.findLotViewIdsBySkuColumns(skuId, warehouseId, sectionId, lotId,
                    condition.expiringBefore(), condition.qualityStatus(), includeEmpty, scoped, scopeIds, pageable);
        }
        if (sortsOn(pageable, "ws.")) {
            return inventoryLotJpaRepository.findLotViewIdsBySectionColumns(skuId, warehouseId, sectionId, lotId,
                    condition.expiringBefore(), condition.qualityStatus(), includeEmpty, scoped, scopeIds, pageable);
        }
        if (pageable.getSort().stream().allMatch(o -> o.getProperty().startsWith("il."))) {
            return inventoryLotJpaRepository.findLotViewIdsByInventoryColumns(skuId, warehouseId, sectionId, lotId,
                    condition.expiringBefore(), condition.qualityStatus(), includeEmpty, scoped, scopeIds, pageable);
        }
        return inventoryLotJpaRepository.findLotViewIds(skuId, warehouseId, sectionId, lotId,
                condition.expiringBefore(), condition.qualityStatus(), includeEmpty, scoped, scopeIds, pageable);
    }

    /** 로트 목록의 유통기한 정렬식. LotController의 정렬 규칙과 같아야 창고×로트 소속 경로를 탄다. */
    private static final String LOT_EXPIRY_SORT = "coalesce(l.expiryDate, {d '9999-12-31'})";

    private static boolean sortsByLotExpiry(Pageable pageable) {
        return pageable.getSort().stream().allMatch(o -> o.getProperty().equals(LOT_EXPIRY_SORT)
                || o.getProperty().equals("l.lotId"));
    }

    /** 유통기한 정렬을 창고×로트 소속의 정렬용 유통기한과 로트 ID로 바꾼다. 둘 다 lot의 값과 같다. */
    private static Pageable onWarehouseLot(Pageable pageable) {
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), Sort.by(pageable.getSort().stream()
                .map(o -> o.withProperty(o.getProperty().equals(LOT_EXPIRY_SORT) ? "lw.lotExpirySortDate" : "lw.lotId"))
                .toList()));
    }

    private static boolean sortsOn(Pageable pageable, String alias) {
        return pageable.getSort().stream().anyMatch(o -> o.getProperty().startsWith(alias));
    }

    private Page<InventoryLotView> lotViewPageByIds(InventoryLotSearchCondition condition, Pageable pageable) {
        Page<Long> idPage = lotViewIds(condition, pageable);
        if (idPage.isEmpty()) {
            return new PageImpl<>(List.of(), pageable, idPage.getTotalElements());
        }
        Map<Long, InventoryLotView> byId = inventoryLotJpaRepository.findLotViewsByIds(idPage.getContent()).stream()
                .collect(Collectors.toMap(InventoryLotView::inventoryLotId, Function.identity()));
        List<InventoryLotView> ordered = idPage.getContent().stream().map(byId::get).toList();
        return new PageImpl<>(ordered, pageable, idPage.getTotalElements());
    }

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
    public PageResult<LowStockItem> findLowStock(LowStockSearchCondition condition, PageCondition page) {
        return PageAdapter.toPageResult(inventoryLotJpaRepository.findLowStock(condition.warehouseId(),
                scoped(condition.warehouseIds()), scopeIds(condition.warehouseIds()), keyword(condition.keyword()),
                PageAdapter.toPageable(page)), page);
    }

    @Override
    public PageResult<InventoryTransactionView> findTransactions(InventoryTransactionSearchCondition condition,
                                                                 PageCondition page) {
        Pageable pageable = PageAdapter.toPageable(page);
        if (sortsOnTransactionColumnsOnly(pageable) && !hasSelectiveLotFilter(condition)) {
            return PageAdapter.toPageResult(transactionPageByIds(condition, pageable), page);
        }
        return PageAdapter.toPageResult(transactionPage(condition, pageable), page);
    }

    /** 정렬이 거래 테이블 컬럼({@code t.*})뿐이면 ID 먼저 뽑는 두 단계 조회를 쓸 수 있다. */
    private static boolean sortsOnTransactionColumnsOnly(Pageable pageable) {
        return pageable.getSort().stream().allMatch(o -> o.getProperty().startsWith("t."));
    }

    /**
     * SKU·로트·구역·재고 로트 조건은 결과를 크게 줄인다. 이때는 조인으로 좁힌 뒤 정렬하는 기존 쿼리가 훨씬 빠르다
     * (SKU 조건에서 두 단계 조회는 created_at 인덱스를 처음부터 훑어 140초 걸렸다).
     */
    private static boolean hasSelectiveLotFilter(InventoryTransactionSearchCondition condition) {
        return condition.skuId() != null || condition.lotId() != null || condition.sectionId() != null
                || condition.inventoryLotId() != null;
    }

    private Page<InventoryTransactionView> transactionPageByIds(InventoryTransactionSearchCondition condition,
                                                                Pageable pageable) {
        boolean scoped = scoped(condition.warehouseIds());
        boolean lotFiltered = scoped || condition.warehouseId() != null;
        Page<Long> idPage = inventoryTransactionJpaRepository.findIds(
                condition.inventoryLotId(), lotFiltered, condition.warehouseId(), scoped,
                scopeIds(condition.warehouseIds()), condition.sectionId(), condition.skuId(),
                condition.lotId(), condition.transactionType(), condition.referenceType(), condition.referenceId(),
                condition.createdFrom(), condition.createdTo(), pageable);
        if (idPage.isEmpty()) {
            return new PageImpl<>(List.of(), pageable, idPage.getTotalElements());
        }
        Map<Long, InventoryTransactionView> byId = inventoryTransactionJpaRepository
                .findViewsByIds(idPage.getContent()).stream()
                .collect(Collectors.toMap(InventoryTransactionView::transactionId, Function.identity()));
        List<InventoryTransactionView> ordered = idPage.getContent().stream().map(byId::get).toList();
        return new PageImpl<>(ordered, pageable, idPage.getTotalElements());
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

    @Override
    public PageResult<LotSummary> findLots(LotSearchCondition condition, PageCondition page) {
        Pageable pageable = PageAdapter.toPageable(page);
        Page<Long> idPage = lotIds(condition, pageable);
        if (idPage.isEmpty()) {
            return PageAdapter.toPageResult(new PageImpl<>(List.of(), pageable, idPage.getTotalElements()), page);
        }
        Map<Long, LotSummary> byId = lotJpaRepository.findSummariesByIds(idPage.getContent()).stream()
                .collect(Collectors.toMap(LotSummary::lotId, Function.identity()));
        List<LotSummary> ordered = idPage.getContent().stream().map(byId::get).toList();
        return PageAdapter.toPageResult(new PageImpl<>(ordered, pageable, idPage.getTotalElements()), page);
    }

    /**
     * 로트 목록 1단계: 정렬은 로트 컬럼뿐이라 로트만 읽어 ID를 뽑는다. SKU 코드·공급처명 정렬은 소속 로트 전부를
     * 조인한 뒤 정렬해야 해서(창고 관리자 1~1.4초) 제공하지 않는다(#398).
     */
    private Page<Long> lotIds(LotSearchCondition condition, Pageable pageable) {
        Long skuId = condition.skuId();
        Long supplierId = condition.supplierId();
        String keyword = keyword(condition.keyword());
        boolean scoped = scoped(condition.warehouseIds());
        List<Long> scopeIds = scopeIds(condition.warehouseIds());
        if (scoped && scopeIds.size() == 1 && sortsByLotExpiry(pageable)) {
            return lotJpaRepository.findWarehouseLotIds(scopeIds.get(0), skuId, supplierId,
                    condition.expiringBefore(), keyword, onWarehouseLot(pageable));
        }
        return lotJpaRepository.findSummaryIds(null, skuId, supplierId, condition.expiringBefore(),
                keyword, scoped, scopeIds, pageable);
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
