package com.kb.wms.inventory.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.EnumName;
import com.kb.wms.common.paging.PageCondition;
import com.kb.wms.common.paging.SortSpec;
import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.common.security.UserRole;
import com.kb.wms.inventory.application.port.in.InventoryQueryUseCase;
import com.kb.wms.inventory.application.port.in.LotUseCase;
import com.kb.wms.inventory.application.port.in.query.InventoryLotSearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventorySearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventorySectionSearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventoryTransactionSearchCondition;
import com.kb.wms.inventory.application.port.in.query.LotSearchCondition;

/**
 * 재고 목록 5개가 컨트롤러에 정의된 정렬 화이트리스트의 모든 필드·방향으로 실제 쿼리(집계식·case·coalesce 포함)와
 * 건수 쿼리까지 오류 없이 도는지 확인한다. 2페이지를 요청해 건수 쿼리를 반드시 실행하게 한다.
 */
@SpringBootTest
@Transactional
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:inventory_list_sort;MODE=MySQL;DB_CLOSE_DELAY=-1"
})
class InventoryListSortIntegrationTest {

    private static final AuthenticatedUser HQ = new AuthenticatedUser(1L, UserRole.HQ_ADMIN, List.of(), List.of());

    @Autowired private InventoryQueryUseCase inventoryQueryUseCase;
    @Autowired private LotUseCase lotUseCase;
    @Autowired private com.kb.wms.inventory.application.port.out.InventoryQueryRepository inventoryQueryRepository;

    @Test
    @DisplayName("SKU별 재고 목록은 허용된 모든 정렬 필드로 커서 조회된다")
    void inventories_allSortFields() {
        forEachCursorSort(InventoryController.SKU_SORT, Map.of("skuCode", "SKU", "skuName", "상품",
                "totalQuantity", 1L, "availableQuantity", 1L, "allocatedQuantity", 1L, "defectiveQuantity", 1L),
                cursor -> inventoryQueryUseCase.getInventories(InventorySearchCondition.unscoped(null, null, null), cursor, HQ));
    }

    @Test
    @DisplayName("구역별 재고 목록은 허용된 모든 정렬 필드로 커서 조회된다")
    void inventoriesBySection_allSortFields() {
        // 서비스는 창고·구역을 필수로 받아 존재를 확인하므로, 빈 DB에서는 쿼리 포트를 직접 부른다.
        forEachCursorSort(InventoryController.SECTION_SORT, Map.of("warehouseId", 1L, "warehouseName", "창고",
                "sectionCode", "A", "skuCode", "SKU", "skuName", "상품", "categoryName", "라켓",
                "totalQuantity", 1L, "availableQuantity", 1L, "allocatedQuantity", 1L, "defectiveQuantity", 1L),
                cursor -> inventoryQueryRepository.findSectionSummaries(
                        InventorySectionSearchCondition.unscoped(null, 1L, null, null, null), cursor));
    }

    @Test
    @DisplayName("로트별 재고 목록은 허용된 모든 정렬 필드로, 커서 앞뒤 조건까지 조회된다")
    void inventoriesByLot_allSortFields() {
        // 정렬 필드마다 커서에 담기는 값의 타입이 다르다. 그 타입으로 커서 조건(비교식)을 만들어 쿼리가 도는지 본다.
        Map<String, Object> samples = Map.of(
                "expiryDate", LocalDate.of(2027, 1, 1), "lotNumber", "LOT-001", "skuCode", "SKU-001",
                "sectionCode", "A-01", "onHandQuantity", 10L, "allocatedQuantity", 0L, "availableQuantity", 10L,
                "qualityStatus", new EnumName("AVAILABLE"), "lastCountedAt", LocalDateTime.of(2026, 1, 1, 0, 0));
        forEachCursorSort(InventoryController.LOT_VIEW_SORT, samples, cursor -> inventoryQueryUseCase.searchInventoriesByLot(
                InventoryLotSearchCondition.unscoped(null, null, null, null, null, null, null), cursor, HQ));
    }

    @Test
    @DisplayName("재고 이력 목록은 허용된 모든 정렬 필드로 조회된다")
    void transactions_allSortFields() {
        forEachSort(InventoryController.TRANSACTION_SORT, page -> inventoryQueryUseCase.getTransactions(
                InventoryTransactionSearchCondition.unscoped(null, null, null, null, null, null, null, null,
                        java.time.LocalDateTime.of(2026, 10, 1, 0, 0), java.time.LocalDateTime.of(2026, 10, 7, 23, 59, 59)),
                page, HQ));
    }

    @Test
    @DisplayName("로트 목록은 허용된 모든 정렬 필드로 조회된다")
    void lots_allSortFields() {
        Map<String, Object> samples = Map.of("expiryDate", LocalDate.of(2027, 1, 1), "lotNumber", "LOT-001",
                "status", new EnumName("ACTIVE"), "createdAt", LocalDateTime.of(2026, 1, 1, 0, 0),
                "unitCost", java.math.BigDecimal.TEN);
        forEachCursorSort(LotController.LIST_SORT, samples, cursor -> lotUseCase.getLots(
                LotSearchCondition.unscoped(null, null, null, null), cursor, HQ));
    }

    private static void forEachSort(SortSpec spec, java.util.function.Consumer<PageCondition> query) {
        List<String> failures = new ArrayList<>();
        for (String field : spec.fieldNames()) {
            for (String direction : List.of("asc", "desc")) {
                run(failures, field + "," + direction, () -> query.accept(PageCondition.of(2, 1, field + "," + direction, spec)));
            }
        }
        // 정렬을 생략한 기본 정렬도 돈다
        run(failures, "(기본 정렬)", () -> query.accept(PageCondition.of(2, 1, null, spec)));
        assertThat(failures).as("쿼리가 실패한 정렬").isEmpty();
    }

    /** 정렬마다 첫 페이지와, 샘플 값을 기준 행으로 둔 다음·이전 페이지를 조회한다. ID 보조 정렬 값은 1이다. */
    private static void forEachCursorSort(SortSpec spec, Map<String, Object> samples,
                                          java.util.function.Consumer<CursorCondition> query) {
        List<String> failures = new ArrayList<>();
        for (String field : spec.fieldNames()) {
            for (String direction : List.of("asc", "desc")) {
                String label = field + "," + direction;
                CursorCondition first = CursorCondition.of(1, label, null, spec);
                run(failures, label, () -> query.accept(first));
                List<Object> after = new ArrayList<>();
                after.add(samples.get(field));
                while (after.size() < first.orders().size()) {
                    after.add(1L);
                }
                for (boolean backward : List.of(false, true)) {
                    run(failures, label + (backward ? " 이전" : " 다음"),
                            () -> query.accept(new CursorCondition(1, first.orders(), after, backward)));
                }
            }
        }
        run(failures, "(기본 정렬)", () -> query.accept(CursorCondition.of(1, null, null, spec)));
        assertThat(failures).as("쿼리가 실패한 정렬").isEmpty();
    }

    private static void run(List<String> failures, String label, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            String message = String.valueOf(e.getMessage());
            failures.add(label + " -> " + message.substring(0, Math.min(message.length(), 300)));
        }
    }
}
