package com.kb.wms.inventory.adapter.out.persistence;

import com.kb.wms.inventory.adapter.in.web.LotController;
import com.kb.wms.inventory.application.port.in.result.InventoryTransactionView;
import com.kb.wms.inventory.application.port.in.result.LotSummary;
import com.kb.wms.common.paging.TestPages;
import com.kb.wms.common.paging.SortDirection;
import com.kb.wms.inventory.adapter.in.web.InventoryController;
import com.kb.wms.common.paging.SortOrder;
import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.auth.application.port.out.UserRepository;
import com.kb.wms.auth.domain.entity.User;
import com.kb.wms.common.security.UserRole;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.transaction.annotation.Transactional;

import com.kb.wms.inventory.application.port.in.query.InventoryLotSearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventorySearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventorySectionSearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventoryTransactionSearchCondition;
import com.kb.wms.inventory.application.port.in.query.LotSearchCondition;
import com.kb.wms.inventory.application.port.in.query.LowStockSearchCondition;
import com.kb.wms.inventory.application.port.in.result.InventoryLotView;
import com.kb.wms.inventory.application.port.in.result.InventorySectionSummary;
import com.kb.wms.inventory.application.port.in.result.InventorySkuSummary;
import com.kb.wms.inventory.application.port.in.result.LowStockItem;
import com.kb.wms.inventory.application.port.out.InventoryLotRepository;
import com.kb.wms.inventory.application.port.out.InventoryQueryRepository;
import com.kb.wms.inventory.application.port.out.InventoryTransactionRepository;
import com.kb.wms.inventory.application.port.out.LotRepository;
import com.kb.wms.inventory.domain.entity.InventoryLot;
import com.kb.wms.inventory.domain.entity.InventoryTransaction;
import com.kb.wms.inventory.domain.entity.Lot;
import com.kb.wms.inventory.domain.enums.QualityStatus;
import com.kb.wms.inventory.domain.enums.ReferenceType;
import com.kb.wms.inventory.domain.enums.TransactionType;
import com.kb.wms.product.adapter.out.persistence.entity.CategoryJpaEntity;
import com.kb.wms.product.adapter.out.persistence.entity.ProductJpaEntity;
import com.kb.wms.product.adapter.out.persistence.entity.ProductSkuJpaEntity;
import com.kb.wms.product.adapter.out.persistence.repository.CategoryJpaRepository;
import com.kb.wms.product.adapter.out.persistence.repository.ProductJpaRepository;
import com.kb.wms.product.adapter.out.persistence.repository.ProductSkuJpaRepository;
import com.kb.wms.product.domain.enums.ProductStatus;
import com.kb.wms.warehouse.adapter.out.persistence.entity.WarehouseJpaEntity;
import com.kb.wms.warehouse.adapter.out.persistence.entity.WarehouseSectionJpaEntity;
import com.kb.wms.warehouse.adapter.out.persistence.repository.WarehouseJpaRepository;
import com.kb.wms.warehouse.adapter.out.persistence.repository.WarehouseSectionJpaRepository;
import com.kb.wms.warehouse.domain.enums.WarehouseStatus;

import jakarta.persistence.EntityManager;

/**
 * 재고 영속성 어댑터(저장·잠금 조회·조회 전용 쿼리) 검증.
 *
 * <p>데이터: SKU-A(안전재고 50), SKU-B(안전재고 10, 재고 없음), SKU-C(안전재고 0)
 * <ul>
 *   <li>창고1: 일반 구역 R1, 불량 구역 D1 / 창고2: 일반 구역 R2</li>
 *   <li>SKU-A 로트: LOT-A(유통기한 2027-01-01), LOT-B(유통기한 없음), LOT-Q(격리)</li>
 *   <li>재고: R1·LOT-A 100(할당 20), D1·LOT-A 5(불량), R2·LOT-B 30, R1·LOT-Q 10</li>
 * </ul>
 */
@SpringBootTest
@Transactional
@TestPropertySource(properties = "spring.flyway.enabled=false")
class InventoryPersistenceAdapterTest {

    private static final CursorCondition LOT_PAGE = TestPages.firstCursor(TestPages.order("l.lotId", SortDirection.ASC));

    private static final CursorCondition SECTION_PAGE = TestPages.firstCursor(TestPages.order("ws.sectionCode", SortDirection.ASC), TestPages.order("ws.sectionId", SortDirection.ASC), TestPages.order("s.skuId", SortDirection.ASC));

    private static final CursorCondition LOW_PAGE = TestPages.firstCursor(TestPages.order("ls.shortageQuantity", SortDirection.DESC), TestPages.order("s.skuCode", SortDirection.ASC), TestPages.order("s.skuId", SortDirection.ASC));

    private static final CursorCondition SKU_PAGE = TestPages.firstCursor(TestPages.order("s.skuCode", SortDirection.ASC), TestPages.order("s.skuId", SortDirection.ASC));

    @Autowired private UserRepository userRepository;
    @Autowired private InventoryQueryRepository inventoryQueryRepository;
    @Autowired private InventoryLotRepository inventoryLotRepository;
    @Autowired private InventoryTransactionRepository inventoryTransactionRepository;
    @Autowired private LotRepository lotRepository;
    @Autowired private ProductSkuJpaRepository productSkuJpaRepository;
    @Autowired private ProductJpaRepository productJpaRepository;
    @Autowired private CategoryJpaRepository categoryJpaRepository;
    @Autowired private WarehouseJpaRepository warehouseJpaRepository;
    @Autowired private WarehouseSectionJpaRepository warehouseSectionJpaRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private InventorySkuSummaryRecorder summaryRecorder;
    @Autowired private InventoryLowStockRecorder lowStockRecorder;

    private Long skuA;
    private Long skuB;
    private Long warehouse1;
    private Long warehouse2;
    private Long sectionR1;
    private Long sectionD1;
    private Long lotA;
    private Long lotQ;
    private Long invR1LotA;
    private Long invD1LotA;
    private Long invR2LotB;
    private Long invR1LotQ;

    @BeforeEach
    void setUp() {
        skuA = sku("SKU-A", "배드민턴 라켓 A", 50L);
        skuB = sku("SKU-B", "셔틀콕 B", 10L);
        sku("SKU-C", "그립 C", 0L);

        warehouse1 = warehouse("WH-1", "서울 물류센터");
        warehouse2 = warehouse("WH-2", "부산 물류센터");
        sectionR1 = section(warehouse1, "R1", "RACK");
        sectionD1 = section(warehouse1, "D1", "DEFECT");
        Long sectionR2 = section(warehouse2, "R2", "RACK");

        lotA = lot(skuA, "LOT-A", LocalDate.of(2027, 1, 1));
        Long lotB = lot(skuA, "LOT-B", null);
        Lot quarantined = Lot.register(skuA, 3L, "LOT-Q", null, null, BigDecimal.valueOf(60000));
        quarantined.quarantine();
        lotQ = lotRepository.save(quarantined).getLotId();

        invR1LotA = inventory(sectionR1, lotA, QualityStatus.AVAILABLE, 100L, 20L);
        invD1LotA = inventory(sectionD1, lotA, QualityStatus.DEFECTIVE, 5L, 0L);
        invR2LotB = inventory(sectionR2, lotB, QualityStatus.AVAILABLE, 30L, 0L);
        invR1LotQ = inventory(sectionR1, lotQ, QualityStatus.AVAILABLE, 10L, 0L);

        entityManager.flush();
        // SKU×창고 합계는 커밋 직전에 반영되는데 이 테스트는 롤백되므로 직접 반영한다.
        summaryRecorder.applyPending();
        // SKU·창고를 서비스 없이 직접 넣어서, 재고가 없는 SKU의 부족 행은 여기서 만든다
        lowStockRecorder.refresh(null, null);
        entityManager.clear();
    }

    @Test
    @DisplayName("SKU 집계: 가용 수량은 품질·로트 상태가 모두 AVAILABLE인 행만 합산하고 불량은 따로 집계한다")
    void skuSummary_allWarehouses() {
        List<InventorySkuSummary> result =
                inventoryQueryRepository.findSkuSummaries(InventorySearchCondition.unscoped(null, null, null), SKU_PAGE).items();

        assertThat(result).hasSize(1);
        InventorySkuSummary a = result.get(0);
        assertThat(a.skuCode()).isEqualTo("SKU-A");
        assertThat(a.totalQuantity()).isEqualTo(145L);      // 100 + 5 + 30 + 10
        assertThat(a.allocatedQuantity()).isEqualTo(20L);
        assertThat(a.defectiveQuantity()).isEqualTo(5L);
        assertThat(a.availableQuantity()).isEqualTo(110L);  // (100-20) + 30, 격리 로트·불량 제외
    }

    @Test
    @DisplayName("SKU 집계: 창고 필터와 키워드(SKU명 부분 일치)가 적용된다")
    void skuSummary_filter() {
        List<InventorySkuSummary> result =
                inventoryQueryRepository.findSkuSummaries(InventorySearchCondition.unscoped(null, warehouse1, "라켓"), SKU_PAGE).items();

        assertThat(result).singleElement().satisfies(a -> {
            assertThat(a.totalQuantity()).isEqualTo(115L);
            assertThat(a.availableQuantity()).isEqualTo(80L);
        });
        assertThat(inventoryQueryRepository.findSkuSummaries(InventorySearchCondition.unscoped(null, null, "셔틀콕"), SKU_PAGE).items())
                .isEmpty();
    }

    @Test
    @DisplayName("로트 단위 조회: 유통기한 오름차순(없으면 뒤로)이고 불량·격리 행의 가용 수량은 0이다")
    void lotViews() {
        List<InventoryLotView> result = inventoryQueryRepository.findLotViews(
                InventoryLotSearchCondition.unscoped(null, warehouse1, null, null, null, null, false));

        assertThat(result).extracting(InventoryLotView::inventoryLotId)
                .containsExactly(invR1LotA, invD1LotA, invR1LotQ);
        assertThat(result).extracting(InventoryLotView::availableQuantity)
                .containsExactly(80L, 0L, 0L);
        assertThat(result.get(0).sectionCode()).isEqualTo("R1");
    }

    @Test
    @DisplayName("SKU별 집계는 SKU마다 한 행이다 (재고 행이 여러 개여도 1건이라 다음 페이지가 없다)")
    void skuSummaries_oneRowPerSku() {
        var result = inventoryQueryRepository.findSkuSummaries(
                InventorySearchCondition.unscoped(null, null, null), TestPages.firstCursor(1, SKU_PAGE.orders().toArray(SortOrder[]::new)));

        assertThat(result.items()).hasSize(1);
        assertThat(result.hasNext()).isFalse();
    }

    @Test
    @DisplayName("로트별 재고는 유통기한 식으로 정렬하면 없는 행이 뒤로 가고(내림차순은 앞), 같으면 재고 ID 순이다")
    void lotViews_sortByExpiryNullsLast() {
        String expiry = "il.lotExpirySortDate";
        InventoryLotSearchCondition all = InventoryLotSearchCondition.unscoped(null, null, null, null, null, null, false);
        CursorCondition asc = TestPages.firstCursor(
                TestPages.order(expiry, SortDirection.ASC), TestPages.order("il.inventoryLotId", SortDirection.ASC));
        CursorCondition desc = TestPages.firstCursor(
                TestPages.order(expiry, SortDirection.DESC), TestPages.order("il.inventoryLotId", SortDirection.DESC));

        // LOT-A(2027-01-01) 두 행이 먼저, 유통기한 없는 행은 뒤
        assertThat(inventoryQueryRepository.findLotViews(all, asc).items())
                .extracting(InventoryLotView::inventoryLotId).containsExactly(invR1LotA, invD1LotA, invR2LotB, invR1LotQ);
        assertThat(inventoryQueryRepository.findLotViews(all, desc).items())
                .extracting(InventoryLotView::inventoryLotId).containsExactly(invR1LotQ, invR2LotB, invD1LotA, invR1LotA);

        // 커서로 넘겨도 같은 순서다: 3건 → 다음 1건 → 이전으로 돌아오면 처음 3건
        CursorCondition size3 = TestPages.firstCursor(3, asc.orders().toArray(SortOrder[]::new));
        var page1 = inventoryQueryRepository.findLotViews(all, size3);
        assertThat(page1.items()).extracting(InventoryLotView::inventoryLotId).containsExactly(invR1LotA, invD1LotA, invR2LotB);
        assertThat(page1.hasNext()).isTrue();
        assertThat(page1.hasPrev()).isFalse();
        var page2 = inventoryQueryRepository.findLotViews(all, TestPages.fromCursor(size3, page1.nextCursor()));
        assertThat(page2.items()).extracting(InventoryLotView::inventoryLotId).containsExactly(invR1LotQ);
        assertThat(page2.hasNext()).isFalse();
        assertThat(page2.hasPrev()).isTrue();
        var back = inventoryQueryRepository.findLotViews(all, TestPages.fromCursor(size3, page2.prevCursor()));
        assertThat(back.items()).extracting(InventoryLotView::inventoryLotId).containsExactly(invR1LotA, invD1LotA, invR2LotB);
        assertThat(back.hasNext()).isTrue();
        assertThat(back.hasPrev()).isFalse();
        // 페이지 없는 전체 조회도 같은 순서다
        assertThat(inventoryQueryRepository.findLotViews(all))
                .extracting(InventoryLotView::inventoryLotId).containsExactly(invR1LotA, invD1LotA, invR2LotB, invR1LotQ);
    }

    @Test
    @DisplayName("SKU 집계를 수량 합계로 정렬하면 합계 순이고, 창고·키워드 조건이 목록·합계에 같이 적용되며, 커서로 정렬마다 앞뒤를 오간다")
    void skuSummaries_sortByQuantity() {
        inventory(sectionR1, lot(skuB, "LOT-SB", null), QualityStatus.AVAILABLE, 200L, 0L);
        summaryRecorder.applyPending();
        String total = "sum(x.totalQuantity)";
        CursorCondition desc = TestPages.firstCursor(
                TestPages.order(total, SortDirection.DESC), TestPages.order("s.skuId", SortDirection.ASC));
        CursorCondition asc = TestPages.firstCursor(
                TestPages.order(total, SortDirection.ASC), TestPages.order("s.skuId", SortDirection.ASC));

        var all = inventoryQueryRepository.findSkuSummaries(InventorySearchCondition.unscoped(null, null, null), desc);
        assertThat(all.items()).extracting(InventorySkuSummary::skuCode, InventorySkuSummary::totalQuantity)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("SKU-B", 200L),
                        org.assertj.core.groups.Tuple.tuple("SKU-A", 145L));

        // 창고2에는 SKU-A(30)만 있다
        var warehouse = inventoryQueryRepository.findSkuSummaries(
                InventorySearchCondition.unscoped(null, warehouse2, null), asc);
        assertThat(warehouse.items()).singleElement()
                .satisfies(a -> assertThat(a.totalQuantity()).isEqualTo(30L));

        var keyword = inventoryQueryRepository.findSkuSummaries(
                InventorySearchCondition.unscoped(null, null, "라켓"), desc);
        assertThat(keyword.items()).extracting(InventorySkuSummary::skuCode).containsExactly("SKU-A");

        // SKU 컬럼 정렬(SKU 테이블)과 수량 합계 정렬(having 조건) 모두 다음·이전 커서가 한 번에 읽은 순서와 같다
        TestPages.assertCursorWalk(InventoryController.SKU_SORT, 2, cursor -> inventoryQueryRepository.findSkuSummaries(
                InventorySearchCondition.unscoped(null, null, null), cursor), InventorySkuSummary::skuId);
    }

    @Test
    @DisplayName("로트별 재고 커서 조회: 창고·SKU·유통기한·담당 창고 조건이 적용된다")
    void lotViews_pagedFilters() {
        CursorCondition byId = TestPages.firstCursor(TestPages.order("il.inventoryLotId", SortDirection.ASC));

        var byWarehouse = inventoryQueryRepository.findLotViews(
                InventoryLotSearchCondition.unscoped(null, warehouse1, null, null, null, null, false), byId);
        assertThat(byWarehouse.items()).extracting(InventoryLotView::inventoryLotId)
                .containsExactly(invR1LotA, invD1LotA, invR1LotQ);

        var expiring = inventoryQueryRepository.findLotViews(InventoryLotSearchCondition.unscoped(
                skuA, null, null, null, LocalDate.of(2027, 6, 30), null, false), byId);
        assertThat(expiring.items()).extracting(InventoryLotView::inventoryLotId)
                .containsExactly(invR1LotA, invD1LotA);

        var scoped = inventoryQueryRepository.findLotViews(new InventoryLotSearchCondition(
                null, null, null, null, null, null, false, List.of(warehouse2)), byId);
        assertThat(scoped.items()).extracting(InventoryLotView::inventoryLotId).containsExactly(invR2LotB);

        assertThat(inventoryQueryRepository.findLotViews(InventoryLotSearchCondition.unscoped(
                skuB, null, null, null, null, null, false), byId).items()).isEmpty();
    }

    @Test
    @DisplayName("로트별 재고를 구역·재고 행·SKU 컬럼으로 정렬해도 순서와 조건이 맞다")
    void lotViews_sortBySectionInventoryAndSkuColumns() {
        CursorCondition bySection = TestPages.firstCursor(
                TestPages.order("ws.sectionCode", SortDirection.ASC), TestPages.order("il.inventoryLotId", SortDirection.ASC));
        var section = inventoryQueryRepository.findLotViews(
                InventoryLotSearchCondition.unscoped(null, warehouse1, null, null, null, null, false), bySection);
        assertThat(section.items()).extracting(InventoryLotView::inventoryLotId)
                .containsExactly(invD1LotA, invR1LotA, invR1LotQ);

        CursorCondition byOnHand = TestPages.firstCursor(
                TestPages.order("il.onHandQuantity", SortDirection.DESC), TestPages.order("il.inventoryLotId", SortDirection.DESC));
        var onHand = inventoryQueryRepository.findLotViews(
                InventoryLotSearchCondition.unscoped(skuA, null, null, null, null, null, false), byOnHand);
        assertThat(onHand.items()).extracting(InventoryLotView::inventoryLotId)
                .containsExactly(invR1LotA, invR2LotB, invR1LotQ, invD1LotA);
        assertThat(inventoryQueryRepository.findLotViews(InventoryLotSearchCondition.unscoped(
                skuB, null, null, null, null, null, false), byOnHand).items()).isEmpty();

        CursorCondition bySku = TestPages.firstCursor(
                TestPages.order("s.skuCode", SortDirection.ASC), TestPages.order("il.inventoryLotId", SortDirection.ASC));
        var sku = inventoryQueryRepository.findLotViews(new InventoryLotSearchCondition(
                null, null, null, null, null, null, false, List.of(warehouse2)), bySku);
        assertThat(sku.items()).extracting(InventoryLotView::inventoryLotId).containsExactly(invR2LotB);
    }

    private static CursorCondition lotCursor(int size, String sort, String cursor) {
        return CursorCondition.of(size, sort, cursor, LotController.LIST_SORT);
    }

    @Test
    @DisplayName("로트 목록은 크기만큼 자르고 다음 커서로 이어 읽으며, 유통기한 없는 로트는 뒤로 간다")
    void lots_pagingAndExpirySort() {
        LotSearchCondition all = LotSearchCondition.unscoped(null, null, null, null);

        var first = inventoryQueryRepository.findLots(all, lotCursor(2, null, null));
        var second = inventoryQueryRepository.findLots(all, lotCursor(2, null, first.nextCursor()));

        assertThat(first.items()).extracting(LotSummary::lotNumber).containsExactly("LOT-A", "LOT-B");
        assertThat(second.items()).extracting(LotSummary::lotNumber).containsExactly("LOT-Q");
        assertThat(second.hasNext()).isFalse();
        assertThat(second.hasPrev()).isTrue();

        // 모든 정렬 필드에서 다음 커서로 끝까지, 이전 커서로 처음까지 같은 순서
        TestPages.assertCursorWalk(LotController.LIST_SORT, 3,
                c -> inventoryQueryRepository.findLots(all, c), LotSummary::lotId);
    }

    @Test
    @DisplayName("담당 창고가 하나면 유통기한 정렬을 창고×로트 소속으로 읽고, 한 창고의 여러 구역 재고는 소속 한 행이다")
    void lots_singleWarehouseExpirySort() {
        CursorCondition byExpiry = lotCursor(20, null, null);
        List<Long> scope = List.of(warehouse1);

        // 창고1: LOT-A(R1·D1 두 구역, 2027-01-01)와 유통기한 없는 LOT-Q
        var all = inventoryQueryRepository.findLots(new LotSearchCondition(null, null, null, null, scope), byExpiry);
        assertThat(all.items()).extracting(LotSummary::lotNumber).containsExactly("LOT-A", "LOT-Q");

        // 창고×로트 소속 경로도 커서로 이어 읽는다
        var page1 = inventoryQueryRepository.findLots(new LotSearchCondition(null, null, null, null, scope),
                lotCursor(1, null, null));
        var page2 = inventoryQueryRepository.findLots(new LotSearchCondition(null, null, null, null, scope),
                lotCursor(1, null, page1.nextCursor()));
        assertThat(page1.items()).extracting(LotSummary::lotNumber).containsExactly("LOT-A");
        assertThat(page2.items()).extracting(LotSummary::lotNumber).containsExactly("LOT-Q");
        assertThat(page2.hasNext()).isFalse();
        var back = inventoryQueryRepository.findLots(new LotSearchCondition(null, null, null, null, scope),
                lotCursor(1, null, page2.prevCursor()));
        assertThat(back.items()).extracting(LotSummary::lotNumber).containsExactly("LOT-A");

        var keyword = inventoryQueryRepository.findLots(new LotSearchCondition(null, null, null, "lot-q", scope), byExpiry);
        assertThat(keyword.items()).extracting(LotSummary::lotNumber).containsExactly("LOT-Q");

        var expiring = inventoryQueryRepository.findLots(
                new LotSearchCondition(null, null, LocalDate.of(2027, 6, 30), null, scope), byExpiry);
        assertThat(expiring.items()).extracting(LotSummary::lotNumber).containsExactly("LOT-A");

        assertThat(inventoryQueryRepository.findLots(
                new LotSearchCondition(skuB, null, null, null, scope), byExpiry).items()).isEmpty();
    }

    @Test
    @DisplayName("재고 이력은 필터·정렬마다 커서로 앞뒤로 넘겨도 한 번에 읽은 순서와 같고, 조건에 맞는 행만 담는다")
    void transactions_cursorWalkAndFilters() {
        for (long before = 0; before < 3; before++) {
            inventoryTransactionRepository.save(InventoryTransaction.record(
                    invR1LotA, TransactionType.INBOUND, before, before + 10, ReferenceType.INBOUND, 6L, null, 5L));
            inventoryTransactionRepository.save(InventoryTransaction.record(
                    invR2LotB, TransactionType.INBOUND, before, before + 30 + before, ReferenceType.INBOUND, 7L, null, 5L));
        }
        inventoryTransactionRepository.save(InventoryTransaction.record(
                invR1LotA, TransactionType.ADJUSTMENT, 100, 97, ReferenceType.ADJUSTMENT, null, "실사 차이", 5L));
        entityManager.flush();
        var lotA = inventoryLotRepository.findById(invR1LotA).orElseThrow();

        // 전체, 창고, 담당 창고 범위, 구역, 로트, SKU 조건은 조인하는 테이블이 서로 다르다
        assertTransactionWalk(7, null, null, null, null, null, null);
        assertTransactionWalk(4, warehouse1, null, null, null, null, null);
        assertTransactionWalk(3, null, null, null, null, null, List.of(warehouse2));
        assertTransactionWalk(4, null, lotA.getSectionId(), null, null, null, null);
        assertTransactionWalk(4, null, null, null, lotA.getLotId(), null, null);
        assertTransactionWalk(7, null, null, skuA, null, null, null);
        assertTransactionWalk(6, null, null, null, null, TransactionType.INBOUND, null);

        // 담당 창고가 없으면 비어 있다
        assertThat(inventoryQueryRepository.findTransactions(new InventoryTransactionSearchCondition(
                null, null, null, null, null, null, null, null, null, null, List.of()),
                CursorCondition.of(20, null, null, InventoryController.TRANSACTION_SORT)).items()).isEmpty();
    }

    private void assertTransactionWalk(int expected, Long warehouseId, Long sectionId, Long skuId, Long lotId,
                                       TransactionType type, List<Long> scope) {
        InventoryTransactionSearchCondition condition = new InventoryTransactionSearchCondition(
                null, warehouseId, sectionId, skuId, lotId, type, null, null, null, null, scope);
        assertThat(inventoryQueryRepository.findTransactions(condition,
                CursorCondition.of(100, null, null, InventoryController.TRANSACTION_SORT)).items()).hasSize(expected);
        TestPages.assertCursorWalk(InventoryController.TRANSACTION_SORT, expected,
                cursor -> inventoryQueryRepository.findTransactions(condition, cursor),
                InventoryTransactionView::transactionId);
    }

    @Test
    @DisplayName("창고 범위: 담당 창고 목록으로 집계·로트 단위·이력을 좁히고, 빈 목록이면 아무것도 보이지 않는다")
    void warehouseScope_restrictsQueries() {
        inventoryTransactionRepository.save(InventoryTransaction.record(
                invR1LotA, TransactionType.INBOUND, 0, 100, ReferenceType.INBOUND, 6L, null, 5L));
        inventoryTransactionRepository.save(InventoryTransaction.record(
                invR2LotB, TransactionType.INBOUND, 0, 30, ReferenceType.INBOUND, 7L, null, 5L));
        entityManager.flush();

        // 창고2만 담당: SKU-A 집계는 창고2 재고(30)뿐이다
        assertThat(inventoryQueryRepository.findSkuSummaries(
                new InventorySearchCondition(null, null, null, List.of(warehouse2)), SKU_PAGE).items())
                .singleElement().satisfies(a -> assertThat(a.totalQuantity()).isEqualTo(30L));
        // 두 창고 모두 담당이면 합산한다
        assertThat(inventoryQueryRepository.findSkuSummaries(
                new InventorySearchCondition(null, null, null, List.of(warehouse1, warehouse2)), SKU_PAGE).items())
                .singleElement().satisfies(a -> assertThat(a.totalQuantity()).isEqualTo(145L));
        // 담당 창고가 없으면 비어 있다
        assertThat(inventoryQueryRepository.findSkuSummaries(
                new InventorySearchCondition(null, null, null, List.of()), SKU_PAGE).items()).isEmpty();

        assertThat(inventoryQueryRepository.findLotViews(new InventoryLotSearchCondition(
                null, null, null, null, null, null, false, List.of(warehouse2))))
                .extracting(InventoryLotView::inventoryLotId).containsExactly(invR2LotB);

        assertThat(inventoryQueryRepository.findTransactions(new InventoryTransactionSearchCondition(
                null, null, null, null, null, null, null, null, null, null, List.of(warehouse1))))
                .singleElement().satisfies(t -> assertThat(t.referenceId()).isEqualTo(6L));
        assertThat(inventoryQueryRepository.findTransactions(new InventoryTransactionSearchCondition(
                null, null, null, null, null, null, null, null, null, null, List.of()))).isEmpty();

        // 안전 재고 미만: 창고2는 SKU-A 가용 30 < 50 (부족 20), 창고1 재고는 합산되지 않는다
        assertThat(inventoryQueryRepository.findLowStock(new LowStockSearchCondition(warehouse2, null, List.of(warehouse2)), LOW_PAGE).items())
                .extracting(LowStockItem::skuCode, LowStockItem::availableQuantity)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("SKU-A", 30L),
                        org.assertj.core.groups.Tuple.tuple("SKU-B", 0L));
        // 담당하지 않는 창고를 고르면 비어 있다
        assertThat(inventoryQueryRepository.findLowStock(new LowStockSearchCondition(warehouse1, null, List.of(warehouse2)), LOW_PAGE).items())
                .isEmpty();
    }

    @Test
    @DisplayName("재고 상세: 창고명·구역·로트 정보를 함께 반환한다")
    void detail() {
        assertThat(inventoryQueryRepository.findDetail(invR1LotA)).hasValueSatisfying(d -> {
            assertThat(d.warehouseName()).isEqualTo("서울 물류센터");
            assertThat(d.lotNumber()).isEqualTo("LOT-A");
            assertThat(d.availableQuantity()).isEqualTo(80L);
            assertThat(d.createdAt()).isNotNull();
        });
        assertThat(inventoryQueryRepository.findDetail(-1L)).isEmpty();
    }

    @Test
    @DisplayName("안전 재고 미만: 창고 범위 가용 재고로 비교하고, 재고 없는 SKU는 가용 0으로 포함, 안전재고 0은 제외")
    void lowStock() {
        // 창고1: SKU-A 가용 80 > 50 이라 제외, SKU-B 가용 0 < 10
        assertThat(inventoryQueryRepository.findLowStock(LowStockSearchCondition.unscoped(warehouse1, null), LOW_PAGE).items())
                .extracting(LowStockItem::skuCode, LowStockItem::availableQuantity, LowStockItem::shortageQuantity)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("SKU-B", 0L, 10L));

        // 창고2: SKU-A 가용 30 <= 50 (부족 20), SKU-B 부족 10 → 부족 수량 내림차순
        assertThat(inventoryQueryRepository.findLowStock(LowStockSearchCondition.unscoped(warehouse2, null), LOW_PAGE).items())
                .extracting(LowStockItem::skuCode, LowStockItem::shortageQuantity)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("SKU-A", 20L),
                        org.assertj.core.groups.Tuple.tuple("SKU-B", 10L));
    }

    @Test
    @DisplayName("안전 재고 미만 목록은 커서로 다음·이전 페이지를 넘기고, 부족 수량 오름차순 정렬도 된다")
    void lowStock_cursorPaging() {
        // 창고2: SKU-A 부족 20, SKU-B 부족 10 (기본 정렬은 부족 수량 내림차순)
        CursorCondition first = CursorCondition.of(1, null, null, InventoryController.LOW_STOCK_SORT);
        var page1 = inventoryQueryRepository.findLowStock(LowStockSearchCondition.unscoped(warehouse2, null), first);
        var page2 = inventoryQueryRepository.findLowStock(LowStockSearchCondition.unscoped(warehouse2, null),
                CursorCondition.of(1, null, page1.nextCursor(), InventoryController.LOW_STOCK_SORT));
        var back = inventoryQueryRepository.findLowStock(LowStockSearchCondition.unscoped(warehouse2, null),
                CursorCondition.of(1, null, page2.prevCursor(), InventoryController.LOW_STOCK_SORT));
        var asc = inventoryQueryRepository.findLowStock(LowStockSearchCondition.unscoped(warehouse2, null),
                CursorCondition.of(20, "shortageQuantity,asc", null, InventoryController.LOW_STOCK_SORT));

        assertThat(page1.items()).extracting(LowStockItem::skuCode).containsExactly("SKU-A");
        assertThat(page2.items()).extracting(LowStockItem::skuCode).containsExactly("SKU-B");
        assertThat(page2.nextCursor()).isNull();
        assertThat(back.items()).extracting(LowStockItem::skuCode).containsExactly("SKU-A");
        assertThat(asc.items()).extracting(LowStockItem::skuCode).containsExactly("SKU-B", "SKU-A");
    }

    @Test
    @DisplayName("안전 재고 미만 목록은 모든 정렬에서 커서로 끝까지 갔다가 처음으로 돌아온다")
    void lowStock_cursorWalkEverySort() {
        TestPages.assertCursorWalk(InventoryController.LOW_STOCK_SORT, 2,
                cursor -> inventoryQueryRepository.findLowStock(LowStockSearchCondition.unscoped(warehouse2, null), cursor),
                LowStockItem::skuId);
    }

    @Test
    @DisplayName("할당 후보: 불량·격리·가용 0 행을 제외하고 FEFO 순서로 반환한다")
    void allocatableStocks() {
        assertThat(inventoryQueryRepository.findAllocatableStocks(warehouse1, skuA))
                .extracting(InventoryLotView::inventoryLotId)
                .containsExactly(invR1LotA);
        assertThat(inventoryQueryRepository.findAllocatableStocks(warehouse1, skuB)).isEmpty();
    }

    @Test
    @DisplayName("잠금 조회: 여러 행을 inventory_lot_id 오름차순으로 반환하고, 빈 목록이면 쿼리 없이 빈 결과")
    void findAllByIdsForUpdate() {
        List<InventoryLot> locked =
                inventoryLotRepository.findAllByIdsForUpdate(List.of(invR1LotQ, invR2LotB, invR1LotA));

        assertThat(locked).extracting(InventoryLot::getInventoryLotId)
                .isSorted()
                .containsExactlyInAnyOrder(invR1LotA, invR2LotB, invR1LotQ);
        assertThat(inventoryLotRepository.findAllByIdsForUpdate(List.of())).isEmpty();
        assertThat(inventoryLotRepository.findBySectionIdAndLotIdForUpdate(sectionR1, lotA))
                .hasValueSatisfying(il -> assertThat(il.getInventoryLotId()).isEqualTo(invR1LotA));
    }

    @Test
    @DisplayName("로트 단위 잠금 조회: 그 로트의 모든 재고 행(품질 불량 포함)만 inventory_lot_id 오름차순으로 반환하고 로트 행도 잠금 조회된다")
    void findAllByLotIdForUpdate() {
        assertThat(inventoryLotRepository.findAllByLotIdForUpdate(lotA))
                .extracting(InventoryLot::getInventoryLotId).containsExactly(invR1LotA, invD1LotA);
        assertThat(inventoryLotRepository.findAllByLotIdForUpdate(999999L)).isEmpty();
        assertThat(lotRepository.findByIdForUpdate(lotA)).isPresent();
        assertThat(lotRepository.findByIdForUpdate(999999L)).isEmpty();
    }

    @Test
    @DisplayName("잠금 조회 후 수량을 바꿔 저장하면 반영된다")
    void lockAndSave() {
        InventoryLot il = inventoryLotRepository.findByIdForUpdate(invR1LotA).orElseThrow();
        il.allocate(30);
        inventoryLotRepository.save(il);
        entityManager.flush();
        entityManager.clear();

        assertThat(inventoryLotRepository.findById(invR1LotA))
                .hasValueSatisfying(saved -> assertThat(saved.getAllocatedQuantity()).isEqualTo(50L));
    }

    @Test
    @DisplayName("이력: 저장한 이력을 재고 행·유형 조건으로 최신순 조회한다")
    void transactions() {
        inventoryTransactionRepository.save(InventoryTransaction.record(
                invR1LotA, TransactionType.INBOUND, 0, 100, ReferenceType.INBOUND, 6L, null, 5L));
        inventoryTransactionRepository.save(InventoryTransaction.record(
                invR1LotA, TransactionType.ADJUSTMENT, 100, 97, ReferenceType.ADJUSTMENT, null, "실사 차이", 5L));
        entityManager.flush();

        assertThat(inventoryQueryRepository.findTransactions(InventoryTransactionSearchCondition.unscoped(
                invR1LotA, null, null, null, null, null, null, null, null, null)))
                .hasSize(2)
                .first()
                .satisfies(t -> {
                    assertThat(t.transactionType()).isEqualTo(TransactionType.ADJUSTMENT);
                    assertThat(t.quantityDelta()).isEqualTo(-3L);
                    assertThat(t.sectionCode()).isEqualTo("R1");
                    assertThat(t.lotNumber()).isEqualTo("LOT-A");
                });

        assertThat(inventoryQueryRepository.findTransactions(InventoryTransactionSearchCondition.unscoped(
                null, warehouse1, null, null, null, TransactionType.INBOUND, null, null, null, null)))
                .singleElement()
                .satisfies(t -> assertThat(t.referenceId()).isEqualTo(6L));
    }

    @Test
    @DisplayName("로트: 유통기한 조건·로트 번호 검색, 단건 조회, find-or-create용 유니크 키 조회")
    void lots() {
        assertThat(inventoryQueryRepository.findLots(
                LotSearchCondition.unscoped(skuA, null, LocalDate.of(2027, 12, 31), null), LOT_PAGE).items())
                .extracting(l -> l.lotNumber())
                .containsExactly("LOT-A");
        assertThat(inventoryQueryRepository.findLots(LotSearchCondition.unscoped(null, null, null, "lot-q"), LOT_PAGE).items())
                .singleElement()
                .satisfies(l -> assertThat(l.skuCode()).isEqualTo("SKU-A"));
        assertThat(inventoryQueryRepository.findLot(lotQ)).isPresent();
        assertThat(lotRepository.findBySkuIdAndSupplierIdAndLotNumber(skuA, 3L, "LOT-A")).isPresent();
    }

    @Test
    @DisplayName("같은 구역·로트로 재고 행을 두 번 저장하면 UNIQUE(section_id, lot_id) 제약을 위반한다")
    void inventoryLot_duplicateSectionAndLot_violatesUniqueConstraint() {
        // IDENTITY 채번 전략이라 save() 시점에 즉시 INSERT가 나가 제약 위반도 그때 발생한다(flush 대기 없음).
        assertThatThrownBy(() -> {
            InventoryLot duplicate = InventoryLot.open(sectionR1, lotA, QualityStatus.AVAILABLE);
            duplicate.increase(1);
            inventoryLotRepository.save(duplicate);
        }).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("같은 SKU·공급처·로트 번호로 로트를 두 번 저장하면 UNIQUE(sku_id, supplier_id, lot_number) 제약을 위반한다")
    void lot_duplicateSkuSupplierLotNumber_violatesUniqueConstraint() {
        assertThatThrownBy(() -> lotRepository.save(
                Lot.register(skuA, 3L, "LOT-A", null, LocalDate.of(2028, 1, 1), BigDecimal.valueOf(70000))))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---------- fixtures ----------

    @Test
    @DisplayName("재고 존재 확인: 보유·할당 수량이 있는 구역·창고만 true, 재고 행이 없거나 0뿐이면 false")
    void existsStock() {
        Long emptySection = section(warehouse1, "E1", "RACK");
        Long emptyWarehouse = warehouse("WH-3", "대구 물류센터");
        inventoryLotRepository.save(InventoryLot.open(emptySection, lotA, QualityStatus.AVAILABLE));
        entityManager.flush();

        assertThat(inventoryQueryRepository.existsStockInSection(sectionR1)).isTrue();
        assertThat(inventoryQueryRepository.existsStockInSection(emptySection)).isFalse();
        assertThat(inventoryQueryRepository.existsStockInWarehouse(warehouse2)).isTrue();
        assertThat(inventoryQueryRepository.existsStockInWarehouse(emptyWarehouse)).isFalse();
    }

    // ---------- fixtures ----------

    private Long sku(String code, String name, long safetyStock) {
        return productSkuJpaRepository.save(ProductSkuJpaEntity.builder()
                .productId(1L).skuCode(code).name(name).unit("EA").currentPurchasePrice(java.math.BigDecimal.ZERO).currentSupplyPrice(java.math.BigDecimal.ZERO)
                .safetyStockQuantity(safetyStock).status(ProductStatus.ACTIVE)
                .build()).getSkuId();
    }

    private Long warehouse(String code, String name) {
        return warehouseJpaRepository.save(WarehouseJpaEntity.builder()
                .warehouseCode(code).name(name).address("주소").totalCapacity(BigDecimal.valueOf(1000))
                .status(WarehouseStatus.ACTIVE)
                .build()).getWarehouseId();
    }

    private Long section(Long warehouseId, String code, String type) {
        return warehouseSectionJpaRepository.save(WarehouseSectionJpaEntity.builder()
                .warehouseId(warehouseId).sectionCode(code).name(code + " 구역").sectionType(type)
                .capacity(BigDecimal.valueOf(500)).currentCapacity(BigDecimal.ZERO)
                .status(WarehouseStatus.ACTIVE)
                .build()).getSectionId();
    }

    private Long lot(Long skuId, String lotNumber, LocalDate expiryDate) {
        return lotRepository.save(Lot.register(skuId, 3L, lotNumber, null, expiryDate, BigDecimal.valueOf(60000)))
                .getLotId();
    }

    private Long inventory(Long sectionId, Long lotId, QualityStatus quality, long onHand, long allocated) {
        InventoryLot il = InventoryLot.open(sectionId, lotId, quality);
        il.increase(onHand);
        if (allocated > 0) {
            il.allocate(allocated);
        }
        return inventoryLotRepository.save(il).getInventoryLotId();
    }

    @Test
    @DisplayName("이력: 처리자 이름을 사용자 테이블 조인으로 담고, 사용자가 없으면 이름만 null이다")
    void transactions_createdByName() {
        User writer = userRepository.save(User.signUp("tx_writer", "hashed", "김처리", "tx_writer@example.com",
                "010-1234-5678", UserRole.WAREHOUSE_MANAGER));
        inventoryTransactionRepository.save(InventoryTransaction.record(
                invR1LotA, TransactionType.INBOUND, 0, 100, ReferenceType.INBOUND, 6L, null, writer.getUserId()));
        inventoryTransactionRepository.save(InventoryTransaction.record(
                invR1LotA, TransactionType.ADJUSTMENT, 100, 97, ReferenceType.ADJUSTMENT, null, "실사 차이",
                writer.getUserId() + 1_000_000L));  // 존재하지 않는 사용자 ID (방금 만든 사용자와 겹치지 않는다)
        entityManager.flush();

        var result = inventoryQueryRepository.findTransactions(InventoryTransactionSearchCondition.unscoped(
                invR1LotA, null, null, null, null, null, null, null, null, null));

        assertThat(result).hasSize(2);
        assertThat(result.stream().filter(t -> t.transactionType() == TransactionType.INBOUND).findFirst()
                .orElseThrow().createdByName()).isEqualTo("김처리");
        assertThat(result.stream().filter(t -> t.transactionType() == TransactionType.ADJUSTMENT).findFirst()
                .orElseThrow().createdByName()).isNull();
    }

    // H2(PostgreSQL 모드)가 category 엔티티의 TINYINT 컬럼을 만들지 못해 이 테이블만 직접 만든다.
    @Sql(statements = "create table if not exists category (category_id bigint generated by default as identity, "
            + "parent_category_id bigint, category_code varchar(50) not null, name varchar(100) not null, "
            + "depth smallint not null, sort_order integer not null, status varchar(20) not null, "
            + "created_at timestamp(6) not null, updated_at timestamp(6) not null, primary key (category_id))",
            config = @SqlConfig(transactionMode = SqlConfig.TransactionMode.ISOLATED))
    @Test
    @DisplayName("구역 × SKU 집계: 창고·구역·SKU 코드 순으로 구역별 수량을 합산하고, 카테고리·창고 범위·보유 0 행 제외가 적용된다")
    void sectionSummaries() {
        Long racket = category("CAT-RK", "라켓");
        Long shoes = category("CAT-SH", "신발");
        Long racketSku = skuOf(product(racket, "P-RK", "프로 라켓"), "SKU-X1", "프로 라켓 3U");
        Long shoesSku = skuOf(product(shoes, "P-SH", "러닝화"), "SKU-X2", "러닝화 260");
        Long lotX1 = lot(racketSku, "LOT-X1", null);
        Long lotX2 = lot(shoesSku, "LOT-X2", null);
        inventory(sectionR1, lotX1, QualityStatus.AVAILABLE, 40L, 10L);
        inventory(sectionD1, lotX1, QualityStatus.DEFECTIVE, 3L, 0L);
        Long sectionR2 = warehouseSectionJpaRepository.findAll().stream()
                .filter(s -> s.getWarehouseId().equals(warehouse2)).findFirst().orElseThrow().getSectionId();
        inventory(sectionR2, lotX2, QualityStatus.AVAILABLE, 20L, 0L);
        inventoryLotRepository.save(InventoryLot.open(
                sectionR1, lot(shoesSku, "LOT-X0", null), QualityStatus.AVAILABLE));  // 보유 0은 제외
        inventory(sectionR1, lot(shoesSku, "LOT-X3", null), QualityStatus.AVAILABLE, 5L, 0L);
        // 구역 합계(ADR-041)는 커밋 직전에 반영되므로 롤백되는 테스트 트랜잭션에서는 직접 반영한다.
        summaryRecorder.applyPending();
        entityManager.flush();
        entityManager.clear();

        // 구역 하나의 SKU별 합계다. 기본 정렬(창고·구역 코드·SKU 코드)이면 R1에서 SKU-X1 → SKU-X2 순서다.
        List<InventorySectionSummary> r1 = inventoryQueryRepository.findSectionSummaries(
                InventorySectionSearchCondition.unscoped(null, sectionR1, null, null, null), SECTION_PAGE).items().stream()
                .filter(r -> r.skuId().equals(racketSku) || r.skuId().equals(shoesSku)).toList();
        assertThat(r1).extracting(InventorySectionSummary::skuCode).containsExactly("SKU-X1", "SKU-X2");
        InventorySectionSummary racketR1 = r1.get(0);
        assertThat(racketR1.sectionCode()).isEqualTo("R1");
        assertThat(racketR1.warehouseName()).isEqualTo("서울 물류센터");
        assertThat(racketR1.categoryName()).isEqualTo("라켓");
        assertThat(racketR1.totalQuantity()).isEqualTo(40L);
        assertThat(racketR1.allocatedQuantity()).isEqualTo(10L);
        assertThat(racketR1.availableQuantity()).isEqualTo(30L);
        assertThat(racketR1.defectiveQuantity()).isEqualTo(0L);
        // 보유 0 행(LOT-X0)은 합산에서 빠진다
        assertThat(r1.get(1).totalQuantity()).isEqualTo(5L);

        InventorySectionSummary racketD1 = inventoryQueryRepository.findSectionSummaries(
                InventorySectionSearchCondition.unscoped(null, sectionD1, null, racketSku, null), SECTION_PAGE).items()
                .getFirst();
        assertThat(racketD1.defectiveQuantity()).isEqualTo(3L);
        assertThat(racketD1.availableQuantity()).isEqualTo(0L);

        // 카테고리·키워드 필터
        assertThat(inventoryQueryRepository.findSectionSummaries(
                InventorySectionSearchCondition.unscoped(null, sectionR1, shoes, null, null), SECTION_PAGE).items())
                .extracting(InventorySectionSummary::skuId).containsExactly(shoesSku);
        assertThat(inventoryQueryRepository.findSectionSummaries(
                InventorySectionSearchCondition.unscoped(warehouse2, sectionR2, null, null, "러닝화"), SECTION_PAGE).items())
                .extracting(InventorySectionSummary::skuId).containsExactly(shoesSku);
        // 창고가 구역과 다르면 비어 있다
        assertThat(inventoryQueryRepository.findSectionSummaries(
                InventorySectionSearchCondition.unscoped(warehouse1, sectionR2, null, null, null), SECTION_PAGE).items())
                .isEmpty();
        // 담당 창고 범위: 창고2만 담당이면 창고1 구역은 보이지 않고, 빈 목록이면 비어 있다
        assertThat(inventoryQueryRepository.findSectionSummaries(
                new InventorySectionSearchCondition(null, sectionR1, null, null, null, List.of(warehouse2)), SECTION_PAGE).items())
                .isEmpty();
        assertThat(inventoryQueryRepository.findSectionSummaries(
                new InventorySectionSearchCondition(null, sectionR2, null, null, null, List.of(warehouse2)), SECTION_PAGE).items())
                .extracting(InventorySectionSummary::skuId).contains(shoesSku);
        assertThat(inventoryQueryRepository.findSectionSummaries(
                new InventorySectionSearchCondition(null, sectionR1, null, null, null, List.of()), SECTION_PAGE).items())
                .isEmpty();

        // 합계 수량 정렬: R1에서 라켓(40) → 러닝화(5)
        CursorCondition byTotal = TestPages.firstCursor(
                TestPages.order("x.totalQuantity", SortDirection.DESC),
                TestPages.order("ws.sectionId", SortDirection.ASC), TestPages.order("s.skuId", SortDirection.ASC));
        InventorySectionSearchCondition inR1 = new InventorySectionSearchCondition(
                null, sectionR1, null, null, null, List.of(warehouse1));
        var byTotalItems = inventoryQueryRepository.findSectionSummaries(inR1, byTotal).items().stream()
                .filter(r -> r.skuId().equals(racketSku) || r.skuId().equals(shoesSku)).toList();
        assertThat(byTotalItems).extracting(InventorySectionSummary::skuId).containsExactly(racketSku, shoesSku);

        // 정렬 필드마다 다음 커서로 끝까지, 이전 커서로 처음까지 돌아온 순서가 한 번에 읽은 순서와 같다
        TestPages.assertCursorWalk(InventoryController.SECTION_SORT, 2,
                cursor -> inventoryQueryRepository.findSectionSummaries(inR1, cursor), InventorySectionSummary::skuId);
    }

    private Long category(String code, String name) {
        return categoryJpaRepository.save(CategoryJpaEntity.builder()
                .categoryCode(code).name(name).depth(1).sortOrder(1).status(ProductStatus.ACTIVE)
                .build()).getCategoryId();
    }

    private Long product(Long categoryId, String code, String name) {
        return productJpaRepository.save(ProductJpaEntity.builder()
                .brandId(1L).categoryId(categoryId).productCode(code).name(name).status(ProductStatus.ACTIVE)
                .build()).getProductId();
    }

    private Long skuOf(Long productId, String code, String name) {
        return productSkuJpaRepository.save(ProductSkuJpaEntity.builder()
                .productId(productId).skuCode(code).name(name).unit("EA")
                .currentPurchasePrice(BigDecimal.ZERO).currentSupplyPrice(BigDecimal.ZERO)
                .safetyStockQuantity(0L).status(ProductStatus.ACTIVE)
                .build()).getSkuId();
    }
}
