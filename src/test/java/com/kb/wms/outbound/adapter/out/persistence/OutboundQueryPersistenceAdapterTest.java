package com.kb.wms.outbound.adapter.out.persistence;

import com.kb.wms.common.paging.TestPages;
import com.kb.wms.common.paging.SortDirection;
import com.kb.wms.common.paging.CursorResult;
import com.kb.wms.common.paging.PageResult;
import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.PageCondition;
import com.kb.wms.auth.application.port.out.UserRepository;
import com.kb.wms.auth.domain.entity.User;
import com.kb.wms.common.security.UserRole;
import jakarta.persistence.EntityManager;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import com.kb.wms.inventory.adapter.out.persistence.entity.InventoryLotJpaEntity;
import com.kb.wms.inventory.adapter.out.persistence.entity.LotJpaEntity;
import com.kb.wms.inventory.adapter.out.persistence.repository.InventoryLotJpaRepository;
import com.kb.wms.inventory.adapter.out.persistence.repository.LotJpaRepository;
import com.kb.wms.inventory.domain.enums.LotStatus;
import com.kb.wms.inventory.domain.enums.QualityStatus;
import com.kb.wms.outbound.adapter.in.web.OutboundController;
import com.kb.wms.outbound.application.port.in.query.OutboundSearchCondition;
import com.kb.wms.outbound.application.port.in.query.StockAllocationSearchCondition;
import com.kb.wms.outbound.application.port.in.result.FefoStockCandidate;
import com.kb.wms.outbound.application.port.in.result.OutboundLineView;
import com.kb.wms.outbound.application.port.in.result.OutboundSummary;
import com.kb.wms.outbound.application.port.in.result.OutboundView;
import com.kb.wms.outbound.application.port.in.result.StockAllocationSummary;
import com.kb.wms.outbound.application.port.in.result.StockAllocationView;
import com.kb.wms.outbound.application.port.out.OutboundQueryRepository;
import com.kb.wms.outbound.application.port.out.OutboundRepository;
import com.kb.wms.outbound.application.port.out.StockAllocationRepository;
import com.kb.wms.outbound.domain.entity.Outbound;
import com.kb.wms.outbound.domain.entity.OutboundLine;
import com.kb.wms.outbound.domain.entity.StockAllocation;
import com.kb.wms.outbound.domain.enums.AllocationStatus;
import com.kb.wms.outbound.domain.enums.OutboundStatus;
import com.kb.wms.product.adapter.out.persistence.entity.ProductSkuJpaEntity;
import com.kb.wms.product.adapter.out.persistence.repository.ProductSkuJpaRepository;
import com.kb.wms.product.domain.enums.ProductStatus;
import com.kb.wms.store.adapter.out.persistence.entity.StoreJpaEntity;
import com.kb.wms.store.adapter.out.persistence.repository.StoreJpaRepository;
import com.kb.wms.store.domain.enums.StoreStatus;
import com.kb.wms.storeorder.adapter.out.persistence.entity.StoreOrderJpaEntity;
import com.kb.wms.storeorder.adapter.out.persistence.entity.StoreOrderLineJpaEntity;
import com.kb.wms.storeorder.adapter.out.persistence.repository.StoreOrderJpaRepository;
import com.kb.wms.storeorder.adapter.out.persistence.repository.StoreOrderLineJpaRepository;
import com.kb.wms.storeorder.domain.enums.StoreOrderLineStatus;
import com.kb.wms.storeorder.domain.enums.StoreOrderStatus;
import com.kb.wms.warehouse.adapter.out.persistence.entity.WarehouseJpaEntity;
import com.kb.wms.warehouse.adapter.out.persistence.entity.WarehouseSectionJpaEntity;
import com.kb.wms.warehouse.adapter.out.persistence.repository.WarehouseJpaRepository;
import com.kb.wms.warehouse.adapter.out.persistence.repository.WarehouseSectionJpaRepository;
import com.kb.wms.warehouse.domain.enums.WarehouseStatus;

/**
 * 출고·재고 할당 조회 쿼리(목록 필터·상세 조인·FEFO 후보) 검증.
 *
 * <p>데이터: 지점 1개, 창고 2개(서울/부산), 구역 3개(서울 2개 + 부산 1개), SKU 2개(A/B).
 * 서울 창고의 SKU-A 재고 행: 유통기한 없음, 유통기한 12-31, 유통기한 11-30(보유 10), 유통기한 11-30(전량 할당), 품질 불량.
 */
@SpringBootTest
@Transactional
@TestPropertySource(properties = "spring.flyway.enabled=false")
class OutboundQueryPersistenceAdapterTest {

    private static final CursorCondition OB_PAGE = CursorCondition.of(100, null, null, OutboundController.LIST_SORT);

    private static final PageCondition AL_PAGE = TestPages.firstPage(
            TestPages.order("a.allocatedAt", SortDirection.DESC), TestPages.order("a.allocationId", SortDirection.DESC));

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 5, 9, 0);

    @Autowired UserRepository userRepository;
    @Autowired EntityManager entityManager;
    @Autowired OutboundQueryRepository queryRepository;
    @Autowired OutboundRepository outboundRepository;
    @Autowired StockAllocationRepository allocationRepository;
    @Autowired StoreJpaRepository storeJpaRepository;
    @Autowired WarehouseJpaRepository warehouseJpaRepository;
    @Autowired WarehouseSectionJpaRepository sectionJpaRepository;
    @Autowired ProductSkuJpaRepository skuJpaRepository;
    @Autowired LotJpaRepository lotJpaRepository;
    @Autowired InventoryLotJpaRepository inventoryLotJpaRepository;
    @Autowired StoreOrderJpaRepository storeOrderJpaRepository;
    @Autowired StoreOrderLineJpaRepository storeOrderLineJpaRepository;

    Long store;
    Long seoul;
    Long busan;
    Long seoulSection1;
    Long seoulSection2;
    Long busanSection;
    Long skuA;
    Long skuB;
    Long order;
    Long otherOrder;
    Long lineA;
    Long lineB;
    Long otherLineA;
    Long lotNoExpiry;
    Long lotLate;
    Long lotEarly;
    Long lotEarlyFull;
    Long lotDefective;
    Long lotBusan;

    @BeforeEach
    void setUp() {
        store = storeJpaRepository.save(StoreJpaEntity.builder()
                .storeCode("ST-1").name("강남점").address("주소").contactNumber("02-1234-5678")
                .status(StoreStatus.ACTIVE).build()).getStoreId();
        seoul = warehouse("WH-SEOUL", "서울 물류센터");
        busan = warehouse("WH-BUSAN", "부산 물류센터");
        seoulSection1 = section(seoul, "A-01", WarehouseStatus.ACTIVE);
        seoulSection2 = section(seoul, "A-02", WarehouseStatus.ACTIVE);
        busanSection = section(busan, "B-01", WarehouseStatus.ACTIVE);
        skuA = sku("SKU-A", "에이 상품");
        skuB = sku("SKU-B", "비 상품");

        lotNoExpiry = inventory(seoulSection1, skuA, "LOT-N", null, 0, 20, 0, QualityStatus.AVAILABLE, LotStatus.AVAILABLE);
        lotLate = inventory(seoulSection1, skuA, "LOT-L", LocalDate.of(2026, 12, 31), 1, 20, 0, QualityStatus.AVAILABLE, LotStatus.AVAILABLE);
        lotEarly = inventory(seoulSection2, skuA, "LOT-E", LocalDate.of(2026, 11, 30), 2, 10, 4, QualityStatus.AVAILABLE, LotStatus.AVAILABLE);
        lotEarlyFull = inventory(seoulSection2, skuA, "LOT-F", LocalDate.of(2026, 11, 30), 3, 5, 5, QualityStatus.AVAILABLE, LotStatus.AVAILABLE);
        lotDefective = inventory(seoulSection1, skuA, "LOT-D", LocalDate.of(2026, 10, 31), 4, 20, 0, QualityStatus.DEFECTIVE, LotStatus.AVAILABLE);
        lotBusan = inventory(busanSection, skuA, "LOT-B", LocalDate.of(2026, 10, 15), 5, 20, 0, QualityStatus.AVAILABLE, LotStatus.AVAILABLE);

        order = order("SO-20261005-0001", seoul);
        otherOrder = order("SO-20261005-0002", busan);
        lineA = line(order, skuA, 50);
        lineB = line(order, skuB, 5);
        otherLineA = line(otherOrder, skuA, 7);
    }

    private Long warehouse(String code, String name) {
        return warehouseJpaRepository.save(WarehouseJpaEntity.builder()
                .warehouseCode(code).name(name).address("주소").totalCapacity(BigDecimal.valueOf(1000))
                .status(WarehouseStatus.ACTIVE).build()).getWarehouseId();
    }

    private Long section(Long warehouseId, String code, WarehouseStatus status) {
        return sectionJpaRepository.save(WarehouseSectionJpaEntity.builder()
                .warehouseId(warehouseId).sectionCode(code).name(code + " 구역").sectionType("STORAGE")
                .capacity(BigDecimal.valueOf(1000)).currentCapacity(BigDecimal.ZERO).status(status)
                .build()).getSectionId();
    }

    private Long sku(String code, String name) {
        return skuJpaRepository.save(ProductSkuJpaEntity.builder()
                .productId(1L).skuCode(code).name(name).unit("EA").currentPurchasePrice(java.math.BigDecimal.ZERO).currentSupplyPrice(java.math.BigDecimal.ZERO)
                .safetyStockQuantity(0L).status(ProductStatus.ACTIVE).build()).getSkuId();
    }

    /** 로트 1개와 재고 행 1개를 만든다. 로트 생성 순서는 seq 순서다. */
    private Long inventory(Long sectionId, Long skuId, String lotNumber, LocalDate expiry, int seq,
                           long onHand, long allocated, QualityStatus quality, LotStatus lotStatus) {
        Long lotId = lotJpaRepository.save(LotJpaEntity.builder()
                .skuId(skuId).supplierId(1L).lotNumber(lotNumber).expiryDate(expiry)
                .status(lotStatus).unitCost(BigDecimal.TEN).build()).getLotId();
        return inventoryLotJpaRepository.save(InventoryLotJpaEntity.builder()
                .sectionId(sectionId).lotId(lotId).onHandQuantity(onHand).allocatedQuantity(allocated)
                .qualityStatus(quality).build()).getInventoryLotId();
    }

    private Long order(String no, Long warehouseId) {
        return storeOrderJpaRepository.save(StoreOrderJpaEntity.builder()
                .orderNo(no).storeId(store).warehouseId(warehouseId).status(StoreOrderStatus.ASSIGNED)
                .requestedAt(NOW).createdBy(1L).build()).getStoreOrderId();
    }

    private Long line(Long orderId, Long skuId, long requested) {
        return storeOrderLineJpaRepository.save(StoreOrderLineJpaEntity.builder()
                .storeOrderId(orderId).skuId(skuId).requestedQuantity(requested).allocatedQuantity(0L)
                .shippedQuantity(0L).requestedUnitSupplyPrice(new BigDecimal("1000"))
                .status(StoreOrderLineStatus.REQUESTED).build()).getStoreOrderLineId();
    }

    private StockAllocation allocation(Long lineId, Long inventoryLotId, long quantity, LocalDateTime at) {
        return allocationRepository.save(StockAllocation.allocate(lineId, inventoryLotId, quantity, 1L, at));
    }

    private Outbound outbound(String no, Long orderId, Long... allocationIds) {
        Outbound saved = outboundRepository.save(Outbound.create(no, orderId, "메모"));
        outboundRepository.saveLines(java.util.Arrays.stream(allocationIds)
                .map(id -> OutboundLine.create(saved.getOutboundId(), id)).toList());
        return saved;
    }

    // ---------- FEFO ----------

    @Test
    @DisplayName("FEFO 후보는 가용 행만 유통기한 빠른 순(없으면 뒤)으로, 가용 수량과 함께 돌려준다")
    void fefoCandidates() {
        List<FefoStockCandidate> candidates = queryRepository.findFefoCandidates(seoul, Set.of(skuA));

        assertThat(candidates).extracting(FefoStockCandidate::inventoryLotId)
                .containsExactly(lotEarly, lotLate, lotNoExpiry);
        assertThat(candidates.get(0).availableQuantity()).isEqualTo(6);
        assertThat(candidates.get(0).skuId()).isEqualTo(skuA);
        assertThat(candidates.get(0).sectionId()).isEqualTo(seoulSection2);
    }

    @Test
    @DisplayName("FEFO 후보는 다른 창고·불량 품질·전량 할당 행을 제외하고 SKU가 없으면 비어 있다")
    void fefoExcludes() {
        assertThat(queryRepository.findFefoCandidates(seoul, Set.of(skuA)))
                .extracting(FefoStockCandidate::inventoryLotId)
                .doesNotContain(lotBusan, lotDefective, lotEarlyFull);
        assertThat(queryRepository.findFefoCandidates(seoul, Set.of(skuB))).isEmpty();
        assertThat(queryRepository.findFefoCandidates(seoul, Set.of())).isEmpty();
    }

    @Test
    @DisplayName("비활성 구역과 가용하지 않은 로트는 후보에서 제외된다")
    void fefoExcludesInactiveSectionAndLot() {
        Long inactive = section(seoul, "A-99", WarehouseStatus.INACTIVE);
        Long inInactive = inventory(inactive, skuA, "LOT-I", LocalDate.of(2026, 10, 1), 6, 10, 0,
                QualityStatus.AVAILABLE, LotStatus.AVAILABLE);
        Long quarantined = inventory(seoulSection1, skuA, "LOT-Q", LocalDate.of(2026, 10, 1), 7, 10, 0,
                QualityStatus.AVAILABLE, LotStatus.QUARANTINED);

        assertThat(queryRepository.findFefoCandidates(seoul, Set.of(skuA)))
                .extracting(FefoStockCandidate::inventoryLotId)
                .doesNotContain(inInactive, quarantined);
    }

    // ---------- 재고 할당 조회 ----------

    @Test
    @DisplayName("할당 목록은 할당 일시 내림차순이고 발주·SKU·로트·구역 정보를 담는다")
    void searchAllocations() {
        StockAllocation older = allocation(lineA, lotEarly, 5, NOW);
        StockAllocation newer = allocation(lineA, lotLate, 3, NOW.plusHours(1));
        allocation(otherLineA, lotBusan, 2, NOW.plusHours(2));

        List<StockAllocationSummary> items = queryRepository.searchAllocations(
                StockAllocationSearchCondition.unscoped(order, null, null, null, null, null, null), AL_PAGE).items();

        assertThat(items).extracting(StockAllocationSummary::allocationId)
                .containsExactly(newer.getAllocationId(), older.getAllocationId());
        StockAllocationSummary first = items.get(1);
        assertThat(first.orderNo()).isEqualTo("SO-20261005-0001");
        assertThat(first.skuCode()).isEqualTo("SKU-A");
        assertThat(first.lotNumber()).isEqualTo("LOT-E");
        assertThat(first.expiryDate()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(first.sectionCode()).isEqualTo("A-02");
        assertThat(first.warehouseId()).isEqualTo(seoul);
        assertThat(first.status()).isEqualTo(AllocationStatus.ALLOCATED);
    }

    @Test
    @DisplayName("할당 목록은 페이지 크기만큼 자르고 전체 건수를 세며, 수량·SKU 코드로 정렬한다")
    void searchAllocations_pagingAndSorting() {
        StockAllocation a5 = allocation(lineA, lotEarly, 5, NOW);
        StockAllocation a3 = allocation(lineA, lotLate, 3, NOW.plusHours(1));
        StockAllocation a2 = allocation(otherLineA, lotBusan, 2, NOW.plusHours(2));
        StockAllocationSearchCondition all = StockAllocationSearchCondition.unscoped(null, null, null, null, null, null, null);

        PageCondition byQuantity = TestPages.firstPage(
                TestPages.order("a.allocatedQuantity", SortDirection.DESC), TestPages.order("a.allocationId", SortDirection.DESC));
        PageResult<StockAllocationSummary> first = queryRepository.searchAllocations(all, new PageCondition(1, 2, byQuantity.orders()));
        PageResult<StockAllocationSummary> second = queryRepository.searchAllocations(all, new PageCondition(2, 2, byQuantity.orders()));

        assertThat(first.items()).extracting(StockAllocationSummary::allocationId)
                .containsExactly(a5.getAllocationId(), a3.getAllocationId());
        assertThat(second.items()).extracting(StockAllocationSummary::allocationId).containsExactly(a2.getAllocationId());
        assertThat(first.totalElements()).isEqualTo(3);
        assertThat(first.totalPages()).isEqualTo(2);

        PageCondition bySku = TestPages.firstPage(
                TestPages.order("k.skuCode", SortDirection.DESC), TestPages.order("a.allocationId", SortDirection.ASC));
        assertThat(queryRepository.searchAllocations(all, bySku).items()).hasSize(3);
    }

    @Test
    @DisplayName("전체 건수는 필터를 적용한 할당 건수다")
    void searchAllocations_countFollowsFilter() {
        allocation(lineA, lotEarly, 5, NOW);
        allocation(lineA, lotLate, 3, NOW.plusHours(1));
        allocation(otherLineA, lotBusan, 2, NOW.plusHours(2));

        PageResult<StockAllocationSummary> result = queryRepository.searchAllocations(
                StockAllocationSearchCondition.unscoped(order, null, null, null, null, null, null), new PageCondition(1, 1, AL_PAGE.orders()));

        assertThat(result.items()).hasSize(1);
        assertThat(result.totalElements()).isEqualTo(2);
    }

    @Test
    @DisplayName("할당 목록은 할당 일시 기간으로 좁히고, 기간 안의 건수만 센다")
    void searchAllocations_periodFilter() {
        allocation(lineA, lotEarly, 5, NOW);
        allocation(lineA, lotLate, 3, NOW.plusDays(1));
        allocation(otherLineA, lotBusan, 2, NOW.plusDays(5));

        PageResult<StockAllocationSummary> inPeriod = queryRepository.searchAllocations(
                StockAllocationSearchCondition.unscoped(null, null, null, null, null, NOW.minusHours(1), NOW.plusDays(2)),
                new PageCondition(1, 20, AL_PAGE.orders()));
        PageResult<StockAllocationSummary> none = queryRepository.searchAllocations(
                StockAllocationSearchCondition.unscoped(null, null, null, null, null, NOW.plusDays(10), NOW.plusDays(11)),
                new PageCondition(1, 20, AL_PAGE.orders()));

        assertThat(inPeriod.items()).hasSize(2);
        assertThat(inPeriod.totalElements()).isEqualTo(2);
        assertThat(none.items()).isEmpty();
        assertThat(none.totalElements()).isZero();
    }

    @Test
    @DisplayName("출고 목록은 항목 수로 정렬하고, 크기만큼 자르며 다음 커서로 이어 읽는다(항목이 여러 줄이어도 출고 1건)")
    void searchOutbounds_pagingAndLineCountSort() {
        StockAllocation a1 = allocation(lineA, lotEarly, 5, NOW);
        StockAllocation a2 = allocation(lineA, lotLate, 3, NOW);
        StockAllocation a3 = allocation(otherLineA, lotBusan, 2, NOW);
        Outbound first = outbound("OB-20261005-0001", order, a1.getAllocationId(), a2.getAllocationId());
        Outbound second = outbound("OB-20261005-0002", otherOrder, a3.getAllocationId());
        OutboundSearchCondition all = OutboundSearchCondition.unscoped(null, null, null, null, null, null, null);

        CursorResult<OutboundSummary> page1 = queryRepository.searchOutbounds(all,
                CursorCondition.of(1, "lineCount,desc", null, OutboundController.LIST_SORT));
        CursorResult<OutboundSummary> page2 = queryRepository.searchOutbounds(all,
                CursorCondition.of(1, "lineCount,desc", page1.nextCursor(), OutboundController.LIST_SORT));

        // 항목 2줄인 출고가 먼저, 1줄인 출고가 다음. 항목 행은 3개지만 출고는 2건
        assertThat(page1.items()).extracting(OutboundSummary::outboundId).containsExactly(first.getOutboundId());
        assertThat(page2.items()).extracting(OutboundSummary::outboundId).containsExactly(second.getOutboundId());
        assertThat(page2.hasNext()).isFalse();

        assertThat(queryRepository.searchOutbounds(all,
                CursorCondition.of(20, "warehouseName,asc", null, OutboundController.LIST_SORT)).items()).hasSize(2);

        // 모든 정렬 필드에서 다음 커서로 끝까지, 이전 커서로 처음까지 같은 순서
        TestPages.assertCursorWalk(OutboundController.LIST_SORT, 2,
                c -> queryRepository.searchOutbounds(all, c), OutboundSummary::outboundId);
    }

    @Test
    @DisplayName("할당 목록 필터: 창고·SKU·상태·키워드")
    void searchAllocationsFilters() {
        StockAllocation a = allocation(lineA, lotEarly, 5, NOW);
        StockAllocation released = allocation(lineA, lotLate, 3, NOW.plusHours(1));
        released.release(NOW.plusHours(2));
        allocationRepository.save(released);
        StockAllocation busanAllocation = allocation(otherLineA, lotBusan, 2, NOW.plusHours(3));

        assertThat(ids(StockAllocationSearchCondition.unscoped(null, busan, null, null, null, null, null)))
                .containsExactly(busanAllocation.getAllocationId());
        assertThat(ids(StockAllocationSearchCondition.unscoped(null, seoul, skuA, AllocationStatus.ALLOCATED, null, null, null)))
                .containsExactly(a.getAllocationId());
        assertThat(ids(StockAllocationSearchCondition.unscoped(null, null, null, AllocationStatus.RELEASED, null, null, null)))
                .containsExactly(released.getAllocationId());
        assertThat(ids(StockAllocationSearchCondition.unscoped(null, null, null, null, "lot-l", null, null)))
                .containsExactly(released.getAllocationId());
        assertThat(ids(StockAllocationSearchCondition.unscoped(null, null, null, null, "SO-20261005-0002", null, null)))
                .containsExactly(busanAllocation.getAllocationId());
        assertThat(ids(StockAllocationSearchCondition.unscoped(null, null, skuB, null, null, null, null))).isEmpty();
        assertThat(ids(StockAllocationSearchCondition.unscoped(null, null, null, null, "  ", null, null))).hasSize(3);
    }

    private List<Long> ids(StockAllocationSearchCondition condition) {
        return queryRepository.searchAllocations(condition, AL_PAGE).items().stream()
                .map(StockAllocationSummary::allocationId).toList();
    }

    @Test
    @DisplayName("할당 ID 목록 요약은 ID 오름차순이고 빈 목록이면 빈 결과")
    void allocationSummariesByIds() {
        StockAllocation a1 = allocation(lineA, lotEarly, 5, NOW);
        StockAllocation a2 = allocation(lineA, lotLate, 3, NOW.plusHours(1));

        assertThat(queryRepository.findAllocationSummaries(Set.of(a2.getAllocationId(), a1.getAllocationId())))
                .extracting(StockAllocationSummary::allocationId)
                .containsExactly(a1.getAllocationId(), a2.getAllocationId());
        assertThat(queryRepository.findAllocationSummaries(Set.of())).isEmpty();
    }

    @Test
    @DisplayName("할당 상세에 지점·발주 항목·구역 정보가 담기고 연결된 출고는 취소되지 않은 것만 찾는다")
    void allocationView() {
        StockAllocation linked = allocation(lineA, lotEarly, 5, NOW);
        StockAllocation inCanceled = allocation(lineA, lotLate, 3, NOW);
        StockAllocation free = allocation(lineA, lotNoExpiry, 2, NOW);
        Outbound active = outbound("OB-20261005-0001", order, linked.getAllocationId());
        Outbound canceled = outbound("OB-20261005-0002", order, inCanceled.getAllocationId());
        canceled.cancel();
        outboundRepository.save(canceled);

        StockAllocationView view = queryRepository.findAllocationView(linked.getAllocationId()).orElseThrow();

        assertThat(view.storeName()).isEqualTo("강남점");
        assertThat(view.requestedQuantity()).isEqualTo(50);
        assertThat(view.skuName()).isEqualTo("에이 상품");
        assertThat(view.sectionName()).isEqualTo("A-02 구역");
        assertThat(view.allocatedBy()).isEqualTo(1L);
        assertThat(queryRepository.findActiveOutboundIdByAllocationId(linked.getAllocationId()))
                .contains(active.getOutboundId());
        assertThat(queryRepository.findActiveOutboundIdByAllocationId(inCanceled.getAllocationId())).isEmpty();
        assertThat(queryRepository.findActiveOutboundIdByAllocationId(free.getAllocationId())).isEmpty();
        assertThat(queryRepository.findAllocationView(999_999L)).isEmpty();
    }

    // ---------- 출고 조회 ----------

    @Test
    @DisplayName("출고 목록은 생성 일시 내림차순이고 항목 수와 창고·지점 이름을 담는다")
    void searchOutbounds() {
        StockAllocation a1 = allocation(lineA, lotEarly, 5, NOW);
        StockAllocation a2 = allocation(lineA, lotLate, 3, NOW);
        StockAllocation a3 = allocation(otherLineA, lotBusan, 2, NOW);
        Outbound first = outbound("OB-20261005-0001", order, a1.getAllocationId(), a2.getAllocationId());
        Outbound second = outbound("OB-20261005-0002", otherOrder, a3.getAllocationId());

        List<OutboundSummary> items = queryRepository.searchOutbounds(
                OutboundSearchCondition.unscoped(null, null, null, null, null, null, null), OB_PAGE).items();

        assertThat(items).extracting(OutboundSummary::outboundId)
                .containsExactly(second.getOutboundId(), first.getOutboundId());
        OutboundSummary firstSummary = items.get(1);
        assertThat(firstSummary.lineCount()).isEqualTo(2);
        assertThat(firstSummary.warehouseName()).isEqualTo("서울 물류센터");
        assertThat(firstSummary.storeName()).isEqualTo("강남점");
        assertThat(firstSummary.orderNo()).isEqualTo("SO-20261005-0001");
        assertThat(firstSummary.status()).isEqualTo(OutboundStatus.READY);
    }

    @Test
    @DisplayName("출고 목록과 상세에 배송 처리자 이름을 사용자 테이블 조인으로 담고, 처리자가 없으면 null이다")
    void shippedByName() {
        User shipper = userRepository.save(User.signUp("ob_shipper", "hashed", "정배송", "ob_shipper@example.com",
                "010-1234-5678", UserRole.WAREHOUSE_MANAGER));
        StockAllocation a1 = allocation(lineA, lotEarly, 5, NOW);
        StockAllocation a2 = allocation(otherLineA, lotBusan, 2, NOW);
        Outbound shipped = outbound("OB-20261005-0001", order, a1.getAllocationId());
        Outbound notShipped = outbound("OB-20261005-0002", otherOrder, a2.getAllocationId());
        entityManager.createQuery("update OutboundJpaEntity o set o.shippedBy = :userId where o.outboundId = :id")
                .setParameter("userId", shipper.getUserId()).setParameter("id", shipped.getOutboundId())
                .executeUpdate();
        entityManager.clear();

        List<OutboundSummary> items = queryRepository.searchOutbounds(
                OutboundSearchCondition.unscoped(null, null, null, null, null, null, null), OB_PAGE).items();

        assertThat(items.stream().filter(s -> s.outboundId().equals(shipped.getOutboundId())).findFirst()
                .orElseThrow().shippedByName()).isEqualTo("정배송");
        assertThat(items.stream().filter(s -> s.outboundId().equals(notShipped.getOutboundId())).findFirst()
                .orElseThrow().shippedByName()).isNull();
        assertThat(queryRepository.findOutboundView(shipped.getOutboundId()).orElseThrow().shippedByName())
                .isEqualTo("정배송");
        assertThat(queryRepository.findOutboundView(notShipped.getOutboundId()).orElseThrow().shippedByName())
                .isNull();
    }

    @Test
    @DisplayName("출고 목록 필터: 상태·창고·발주·키워드·기간")
    void searchOutboundsFilters() {
        StockAllocation a1 = allocation(lineA, lotEarly, 5, NOW);
        StockAllocation a3 = allocation(otherLineA, lotBusan, 2, NOW);
        Outbound seoulOutbound = outbound("OB-20261005-0001", order, a1.getAllocationId());
        Outbound busanOutbound = outbound("OB-20261005-0002", otherOrder, a3.getAllocationId());
        busanOutbound.startPicking();
        outboundRepository.save(busanOutbound);

        assertThat(outboundIds(OutboundSearchCondition.unscoped(OutboundStatus.PICKING, null, null, null, null, null, null)))
                .containsExactly(busanOutbound.getOutboundId());
        assertThat(outboundIds(OutboundSearchCondition.unscoped(null, seoul, null, null, null, null, null)))
                .containsExactly(seoulOutbound.getOutboundId());
        assertThat(outboundIds(OutboundSearchCondition.unscoped(null, null, store, order, null, null, null)))
                .containsExactly(seoulOutbound.getOutboundId());
        assertThat(outboundIds(OutboundSearchCondition.unscoped(null, null, null, null, "ob-20261005-0002", null, null)))
                .containsExactly(busanOutbound.getOutboundId());
        assertThat(outboundIds(OutboundSearchCondition.unscoped(null, null, null, null, "SO-20261005-0001", null, null)))
                .containsExactly(seoulOutbound.getOutboundId());
        assertThat(outboundIds(OutboundSearchCondition.unscoped(null, null, null, null, null,
                LocalDateTime.now().plusDays(1), null))).isEmpty();
        assertThat(outboundIds(OutboundSearchCondition.unscoped(null, null, null, null, null,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(1)))).hasSize(2);
    }

    private List<Long> outboundIds(OutboundSearchCondition condition) {
        return queryRepository.searchOutbounds(condition, OB_PAGE).items().stream().map(OutboundSummary::outboundId).toList();
    }

    @Test
    @DisplayName("출고 상세 헤더와 항목은 피킹 위치·할당 수량을 담고 금액은 피킹 전 null이다")
    void outboundDetails() {
        StockAllocation a1 = allocation(lineA, lotEarly, 5, NOW);
        StockAllocation a2 = allocation(lineA, lotLate, 3, NOW);
        Outbound saved = outbound("OB-20261005-0001", order, a1.getAllocationId(), a2.getAllocationId());

        OutboundView view = queryRepository.findOutboundView(saved.getOutboundId()).orElseThrow();
        List<OutboundLineView> lines = queryRepository.findOutboundLineViews(saved.getOutboundId());

        assertThat(view.outboundNo()).isEqualTo("OB-20261005-0001");
        assertThat(view.note()).isEqualTo("메모");
        assertThat(view.warehouseName()).isEqualTo("서울 물류센터");
        assertThat(view.deliveredAt()).isNull();
        assertThat(lines).extracting(OutboundLineView::allocationId)
                .containsExactly(a1.getAllocationId(), a2.getAllocationId());
        OutboundLineView line = lines.get(0);
        assertThat(line.skuCode()).isEqualTo("SKU-A");
        assertThat(line.unit()).isEqualTo("EA");
        assertThat(line.lotNumber()).isEqualTo("LOT-E");
        assertThat(line.sectionCode()).isEqualTo("A-02");
        assertThat(line.allocatedQuantity()).isEqualTo(5);
        assertThat(line.shippedQuantity()).isZero();
        assertThat(line.confirmedUnitSupplyPrice()).isNull();
        assertThat(line.lineAmount()).isNull();
        assertThat(queryRepository.findOutboundView(999_999L)).isEmpty();
    }

    @Test
    @DisplayName("피킹 확정 후 항목 금액은 출고 수량 × 확정 공급 단가다")
    void outboundLineAmount() {
        StockAllocation a = allocation(lineA, lotEarly, 5, NOW);
        Outbound saved = outbound("OB-20261005-0001", order, a.getAllocationId());
        OutboundLine line = outboundRepository.findLinesByOutboundId(saved.getOutboundId()).get(0);
        line.confirmPicking(4, 5, new BigDecimal("1500.00"));
        outboundRepository.saveLines(List.of(line));

        OutboundLineView view = queryRepository.findOutboundLineViews(saved.getOutboundId()).get(0);

        assertThat(view.shippedQuantity()).isEqualTo(4);
        assertThat(view.lineAmount()).isEqualByComparingTo("6000.00");
    }

    @Test
    @DisplayName("할당 상세에 처리자 이름을 사용자 테이블 조인으로 담고, 사용자가 없으면 이름만 null이다")
    void allocationView_allocatedByName() {
        User picker = userRepository.save(User.signUp("al_picker", "hashed", "이할당", "al_picker@example.com",
                "010-1234-5678", UserRole.WAREHOUSE_MANAGER));
        StockAllocation named = allocation(lineA, lotEarly, 5, NOW);
        StockAllocation unnamed = allocation(lineA, lotLate, 3, NOW);
        entityManager.createQuery(
                        "update StockAllocationJpaEntity a set a.allocatedBy = :userId where a.allocationId = :id")
                .setParameter("userId", picker.getUserId()).setParameter("id", named.getAllocationId())
                .executeUpdate();
        // 방금 만든 사용자와 절대 겹치지 않는 존재하지 않는 사용자 ID
        long nobody = picker.getUserId() + 1_000_000L;
        entityManager.createQuery(
                        "update StockAllocationJpaEntity a set a.allocatedBy = :userId where a.allocationId = :id")
                .setParameter("userId", nobody).setParameter("id", unnamed.getAllocationId())
                .executeUpdate();
        entityManager.clear();

        assertThat(queryRepository.findAllocationView(named.getAllocationId()).orElseThrow().allocatedByName())
                .isEqualTo("이할당");
        StockAllocationView other = queryRepository.findAllocationView(unnamed.getAllocationId()).orElseThrow();
        assertThat(other.allocatedBy()).isEqualTo(nobody);
        assertThat(other.allocatedByName()).isNull();
    }
}
