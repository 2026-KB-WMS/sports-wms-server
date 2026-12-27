package com.kb.wms.inventory.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static com.kb.wms.common.security.TestAuth.signInAsHqAdmin;
import static com.kb.wms.common.security.TestAuth.warehouseManager;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kb.wms.common.paging.SortOrder;
import com.kb.wms.common.paging.SortDirection;
import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.CursorResult;
import com.kb.wms.common.paging.TestPages;
import com.kb.wms.common.exception.BusinessException;
import com.kb.wms.common.exception.ErrorCode;
import com.kb.wms.inventory.application.port.in.InventoryAdjustmentUseCase;
import com.kb.wms.inventory.application.port.in.InventoryQueryUseCase;
import com.kb.wms.inventory.application.port.in.command.InventoryAdjustCommand;
import com.kb.wms.inventory.application.port.in.query.InventoryLotSearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventorySearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventorySectionSearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventoryTransactionSearchCondition;
import com.kb.wms.inventory.application.port.in.query.LowStockSearchCondition;
import com.kb.wms.inventory.application.port.in.result.InventoryAdjustmentResult;
import com.kb.wms.inventory.application.port.in.result.InventoryDetail;
import com.kb.wms.inventory.application.port.in.result.InventoryLotView;
import com.kb.wms.inventory.application.port.in.result.InventorySectionSummary;
import com.kb.wms.inventory.application.port.in.result.InventorySkuSummary;
import com.kb.wms.inventory.application.port.in.result.InventoryTransactionView;
import com.kb.wms.inventory.application.port.in.result.LowStockItem;
import com.kb.wms.inventory.domain.entity.InventoryLot;
import com.kb.wms.inventory.domain.entity.InventoryTransaction;
import com.kb.wms.inventory.domain.enums.QualityStatus;
import com.kb.wms.inventory.domain.enums.ReferenceType;
import com.kb.wms.inventory.domain.enums.TransactionType;
import com.kb.wms.inventory.exception.InventoryErrorCode;

/**
 * InventoryController의 조회·조정 엔드포인트 전체(9개)에 대한 웹 계층 테스트.
 * #55에서 추가된 MethodArgumentTypeMismatchException 처리 검증은 그대로 유지한다.
 */
@WebMvcTest(InventoryController.class)
@AutoConfigureMockMvc(addFilters = false)
class InventoryControllerTest {

    @Autowired
    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @MockitoBean
    private InventoryQueryUseCase inventoryQueryUseCase;
    @MockitoBean
    private InventoryAdjustmentUseCase inventoryAdjustmentUseCase;

    @BeforeEach
    void signIn() {
        signInAsHqAdmin();
    }


    private record TestAdjustRequest(Long inventoryLotId, Long beforeQuantity, Long afterQuantity, String reason) {
    }

    @Test
    @DisplayName("inventoryId가 숫자가 아니면 400 VALIDATION_ERROR를 반환한다")
    void getInventory_nonNumericId_returnsValidationError() throws Exception {
        mockMvc.perform(get("/api/v1/inventory/{inventoryId}", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("GET /api/v1/inventory: SKU 기준 재고 요약 목록을 반환한다")
    void getInventories_success() throws Exception {
        InventorySkuSummary summary = new InventorySkuSummary(1L, "SKU-001", "상품A", "EA", 100L, 80L, 20L, 0L);
        when(inventoryQueryUseCase.getInventories(eq(InventorySearchCondition.unscoped(1L, 2L, "상품")), any(), any()))
                .thenReturn(TestPages.cursorResultOf(List.of(summary)));

        mockMvc.perform(get("/api/v1/inventory")
                        .param("skuId", "1").param("warehouseId", "2").param("keyword", "상품"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].skuCode").value("SKU-001"))
                .andExpect(jsonPath("$.data.items[0].totalQuantity").value(100))
                .andExpect(jsonPath("$.data.items[0].availableQuantity").value(80));
    }

    @Test
    @DisplayName("GET /api/v1/inventory/by-lot: 로트·구역 단위 재고 목록을 반환한다")
    void getInventoriesByLot_success() throws Exception {
        InventoryLotView view = new InventoryLotView(1L, 2L, "LOT-001", 3L, "SKU-001", "상품A",
                4L, 5L, "A-01", "1구역", 100L, 20L, 80L, QualityStatus.AVAILABLE, null, null);
        when(inventoryQueryUseCase.searchInventoriesByLot(any(InventoryLotSearchCondition.class), any(), any()))
                .thenReturn(TestPages.cursorResultOf(List.of(view)));

        mockMvc.perform(get("/api/v1/inventory/by-lot").param("sectionId", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].inventoryLotId").value(1))
                .andExpect(jsonPath("$.data.items[0].sectionCode").value("A-01"))
                .andExpect(jsonPath("$.data.items[0].availableQuantity").value(80));
    }

    @Test
    @DisplayName("GET /api/v1/inventory/by-section: 구역 × SKU 집계 목록을 반환한다")
    void getInventoriesBySection_success() throws Exception {
        InventorySectionSummary summary = new InventorySectionSummary(4L, "서울센터", 5L, "A-01", "1구역",
                3L, "SKU-001", "상품A", "EA", 7L, "라켓", 100L, 80L, 20L, 0L);
        when(inventoryQueryUseCase.getInventoriesBySection(any(InventorySectionSearchCondition.class), any(), any()))
                .thenReturn(TestPages.cursorResultOf(List.of(summary)));

        mockMvc.perform(get("/api/v1/inventory/by-section").param("categoryId", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].warehouseName").value("서울센터"))
                .andExpect(jsonPath("$.data.items[0].sectionCode").value("A-01"))
                .andExpect(jsonPath("$.data.items[0].categoryName").value("라켓"))
                .andExpect(jsonPath("$.data.items[0].availableQuantity").value(80));
    }

    @Test
    @DisplayName("GET /api/v1/inventory/{inventoryId}: 재고 상세를 반환한다")
    void getInventory_success() throws Exception {
        InventoryDetail detail = new InventoryDetail(1L, 1L, "서울센터", 1L, "A-01", "1구역", 1L, "SKU-001", "상품A",
                "EA", 1L, "LOT-001", 3L, "한빛식품", null, null, null, null, 100L, 20L, 80L, QualityStatus.AVAILABLE,
                null, null, null);
        when(inventoryQueryUseCase.getInventory(eq(1L), any())).thenReturn(detail);

        mockMvc.perform(get("/api/v1/inventory/{inventoryId}", 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.skuCode").value("SKU-001"))
                .andExpect(jsonPath("$.data.supplierName").value("한빛식품"))
                .andExpect(jsonPath("$.data.onHandQuantity").value(100))
                .andExpect(jsonPath("$.data.availableQuantity").value(80));
    }

    @Test
    @DisplayName("GET /api/v1/inventory/{inventoryId}: 존재하지 않으면 404 INVENTORY_NOT_FOUND를 반환한다")
    void getInventory_notFound() throws Exception {
        when(inventoryQueryUseCase.getInventory(eq(999L), any()))
                .thenThrow(new BusinessException(InventoryErrorCode.INVENTORY_NOT_FOUND));

        mockMvc.perform(get("/api/v1/inventory/{inventoryId}", 999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("INVENTORY_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET /api/v1/inventory/low-stock: 안전 재고 미만 SKU 목록을 반환한다")
    void getLowStock_success() throws Exception {
        LowStockItem item = new LowStockItem(1L, "SKU-001", "상품A", "EA", 50L, 30L, 20L);
        when(inventoryQueryUseCase.getLowStock(eq(LowStockSearchCondition.unscoped(1L, null)), any(), any()))
                .thenReturn(TestPages.cursorResultOf(List.of(item)));

        mockMvc.perform(get("/api/v1/inventory/low-stock").param("warehouseId", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].skuCode").value("SKU-001"))
                .andExpect(jsonPath("$.data.items[0].shortageQuantity").value(20))
                .andExpect(jsonPath("$.data.cursorInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.pageInfo").doesNotExist());

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(inventoryQueryUseCase).getLowStock(any(), captor.capture(), any());
        assertThat(captor.getValue().first()).isTrue();
        assertThat(captor.getValue().size()).isEqualTo(20);
        assertThat(captor.getValue().orders().get(0).property()).isEqualTo("ls.shortageQuantity");
    }

    @Test
    @DisplayName("재고 부족 목록은 size·sort·cursor를 넘기고, 허용되지 않은 sort·size와 잘못된 cursor는 400을 반환한다")
    void getLowStock_cursorPaging() throws Exception {
        when(inventoryQueryUseCase.getLowStock(any(), any(), any()))
                .thenReturn(new CursorResult<>(List.of(), 5, "skuCode,asc", null, null));
        CursorCondition bySkuCode = CursorCondition.of(5, "skuCode,asc", null, InventoryController.LOW_STOCK_SORT);
        String next = CursorResult.of(List.of("x"), List.of(List.<Object>of("SKU-009", 9L)), true, bySkuCode)
                .nextCursor();

        mockMvc.perform(get("/api/v1/inventory/low-stock").param("warehouseId", "1").param("size", "5")
                        .param("sort", "skuCode,asc").param("cursor", next))
                .andExpect(status().isOk());
        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(inventoryQueryUseCase).getLowStock(any(), captor.capture(), any());
        assertThat(captor.getValue().first()).isFalse();
        assertThat(captor.getValue().size()).isEqualTo(5);

        mockMvc.perform(get("/api/v1/inventory/low-stock").param("warehouseId", "1").param("sort", "unknown,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/v1/inventory/low-stock").param("warehouseId", "1").param("size", "101"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/inventory/low-stock").param("warehouseId", "1").param("cursor", "not-a-cursor"))
                .andExpect(status().isBadRequest());
        // 다른 정렬로 만든 커서는 거절한다
        mockMvc.perform(get("/api/v1/inventory/low-stock").param("warehouseId", "1")
                        .param("sort", "skuName,asc").param("cursor", next))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("GET /api/v1/inventory/transactions: 조건에 맞는 이력 목록을 반환한다")
    void getTransactions_success() throws Exception {
        InventoryTransactionView view = new InventoryTransactionView(1L, 2L, 3L, 4L, "A-01", 5L, "SKU-001",
                6L, "LOT-001", TransactionType.ADJUSTMENT, -3L, 100L, 97L, ReferenceType.ADJUSTMENT, null,
                "실사 조정", 9L, "김작성", LocalDateTime.of(2026, 1, 1, 0, 0));
        when(inventoryQueryUseCase.getTransactions(any(InventoryTransactionSearchCondition.class), any(), any()))
                .thenReturn(TestPages.cursorResultOf(List.of(view)));

        mockMvc.perform(get("/api/v1/inventory/transactions").param("skuId", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].transactionId").value(1))
                .andExpect(jsonPath("$.data.items[0].transactionType").value("ADJUSTMENT"))
                .andExpect(jsonPath("$.data.items[0].quantityDelta").value(-3))
                .andExpect(jsonPath("$.data.items[0].createdByName").value("김작성"));
    }

    @Test
    @DisplayName("GET /api/v1/inventory/{inventoryId}/transactions: 해당 재고의 이력만 반환한다")
    void getTransactionsOf_success() throws Exception {
        InventoryTransactionView view = new InventoryTransactionView(1L, 1L, 3L, 4L, "A-01", 5L, "SKU-001",
                6L, "LOT-001", TransactionType.INBOUND, 50L, 50L, 100L, ReferenceType.INBOUND, 7L,
                null, 9L, "김작성", LocalDateTime.of(2026, 1, 1, 0, 0));
        when(inventoryQueryUseCase.getTransactionsOf(eq(1L), any(InventoryTransactionSearchCondition.class), any()))
                .thenReturn(List.of(view));

        mockMvc.perform(get("/api/v1/inventory/{inventoryId}/transactions", 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.inventoryLotId").value(1))
                .andExpect(jsonPath("$.data.items[0].transactionType").value("INBOUND"))
                .andExpect(jsonPath("$.data.items[0].createdByName").value("김작성"));
    }

    @Test
    @DisplayName("POST /api/v1/inventory/adjustments: 조정에 성공하면 201과 조정 결과를 반환한다")
    void adjust_success() throws Exception {
        InventoryLot inventoryLot = InventoryLot.open(10L, 20L, QualityStatus.AVAILABLE);
        inventoryLot.increase(100L);
        inventoryLot.increase(20L);
        InventoryTransaction transaction = InventoryTransaction.record(
                1L, TransactionType.ADJUSTMENT, 100L, 120L, ReferenceType.ADJUSTMENT, null, "실사 반영", 9L);
        when(inventoryAdjustmentUseCase.adjust(any(InventoryAdjustCommand.class), any()))
                .thenReturn(new InventoryAdjustmentResult(transaction, inventoryLot));

        mockMvc.perform(post("/api/v1/inventory/adjustments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new TestAdjustRequest(1L, 100L, 120L, "실사 반영"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.afterQuantity").value(120))
                .andExpect(jsonPath("$.data.inventory.onHandQuantity").value(120));
    }

    @Test
    @DisplayName("POST /api/v1/inventory/adjustments: 필수 값이 없으면 400 VALIDATION_ERROR를 반환한다")
    void adjust_missingRequiredFields_returnsValidationError() throws Exception {
        mockMvc.perform(post("/api/v1/inventory/adjustments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new TestAdjustRequest(1L, 100L, 120L, null))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("POST /api/v1/inventory/adjustments: 화면 수량이 현재 값과 다르면 409 STALE_QUANTITY를 반환한다")
    void adjust_staleQuantity_returnsConflict() throws Exception {
        when(inventoryAdjustmentUseCase.adjust(any(InventoryAdjustCommand.class), any()))
                .thenThrow(new BusinessException(InventoryErrorCode.STALE_QUANTITY));

        mockMvc.perform(post("/api/v1/inventory/adjustments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new TestAdjustRequest(1L, 99L, 120L, "실사 반영"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("STALE_QUANTITY"));
    }

    @Test
    @DisplayName("조정 처리자와 조회 주체로 토큰 사용자를 서비스에 넘긴다")
    void passesPrincipalToUseCases() throws Exception {
        InventoryLot inventoryLot = InventoryLot.open(10L, 20L, QualityStatus.AVAILABLE);
        inventoryLot.increase(120L);
        InventoryTransaction transaction = InventoryTransaction.record(
                1L, TransactionType.ADJUSTMENT, 100L, 120L, ReferenceType.ADJUSTMENT, null, "실사 반영", 9L);
        when(inventoryAdjustmentUseCase.adjust(any(InventoryAdjustCommand.class), any()))
                .thenReturn(new InventoryAdjustmentResult(transaction, inventoryLot));
        when(inventoryQueryUseCase.getInventories(any(InventorySearchCondition.class), any(), any())).thenReturn(TestPages.cursorResultOf(List.of()));

        mockMvc.perform(post("/api/v1/inventory/adjustments").with(warehouseManager(9L, 1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TestAdjustRequest(1L, 100L, 120L, "실사 반영"))))
                .andExpect(status().isCreated());
        mockMvc.perform(get("/api/v1/inventory").with(warehouseManager(9L, 1L))).andExpect(status().isOk());

        verify(inventoryAdjustmentUseCase).adjust(
                eq(new InventoryAdjustCommand(1L, 100L, 120L, "실사 반영", 9L)),
                argThat(user -> user.userId().equals(9L) && user.warehouseIds().equals(List.of(1L))));
        verify(inventoryQueryUseCase).getInventories(
                eq(InventorySearchCondition.unscoped(null, null, null)), any(),
                argThat(user -> user.userId().equals(9L)));
    }

    @Test
    @DisplayName("서비스가 던진 403 FORBIDDEN은 그대로 응답된다")
    void forbiddenFromServiceIsReturned() throws Exception {
        when(inventoryQueryUseCase.getInventory(eq(1L), any()))
                .thenThrow(new BusinessException(ErrorCode.FORBIDDEN));

        mockMvc.perform(get("/api/v1/inventory/{inventoryId}", 1L).with(warehouseManager(9L, 2L)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("POST /api/v1/inventory/adjustments: JSON 형식이 깨졌으면 400 VALIDATION_ERROR를 반환한다")
    void adjust_malformedJson_returnsValidationError() throws Exception {
        mockMvc.perform(post("/api/v1/inventory/adjustments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inventoryLotId\": 1, \"beforeQuantity\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("GET /api/v1/inventory/by-lot: 허용되지 않은 enum 값이면 400 VALIDATION_ERROR를 반환한다")
    void getByLot_invalidEnum_returnsValidationError() throws Exception {
        mockMvc.perform(get("/api/v1/inventory/by-lot").param("qualityStatus", "BROKEN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("SKU별 재고 목록은 size·sort·cursor를 커서 조건으로 넘기고 cursorInfo를 담아 반환한다")
    void inventories_paging() throws Exception {
        CursorCondition base = CursorCondition.of(5, "skuName,asc", null, InventoryController.SKU_SORT);
        String cursor = CursorResult.of(List.of("x"), List.of(List.<Object>of("상품A", 9L)), true, base).nextCursor();
        when(inventoryQueryUseCase.getInventories(any(InventorySearchCondition.class), any(), any()))
                .thenReturn(new CursorResult<>(List.of(), 5, "skuName,asc", "next-c", "prev-c"));

        mockMvc.perform(get("/api/v1/inventory").param("size", "5").param("sort", "skuName,asc").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.pageInfo").doesNotExist())
                .andExpect(jsonPath("$.data.cursorInfo.size").value(5))
                .andExpect(jsonPath("$.data.cursorInfo.sort").value("skuName,asc"))
                .andExpect(jsonPath("$.data.cursorInfo.nextCursor").value("next-c"))
                .andExpect(jsonPath("$.data.cursorInfo.prevCursor").value("prev-c"));

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(inventoryQueryUseCase).getInventories(any(InventorySearchCondition.class), captor.capture(), any());
        assertThat(captor.getValue().size()).isEqualTo(5);
        assertThat(captor.getValue().orders()).extracting(SortOrder::property).containsExactly("s.name", "s.skuId");
        assertThat(captor.getValue().orders()).extracting(SortOrder::direction).containsOnly(SortDirection.ASC);
        assertThat(captor.getValue().after()).containsExactly("상품A", 9L);
    }

    @Test
    @DisplayName("SKU별 재고 목록은 size·sort·cursor를 생략하면 첫 페이지, 20건, 기본 정렬(skuCode,asc)이다")
    void inventories_defaultPaging() throws Exception {
        when(inventoryQueryUseCase.getInventories(any(InventorySearchCondition.class), any(), any()))
                .thenReturn(new CursorResult<>(List.of(), 20, "skuCode,asc", null, null));

        mockMvc.perform(get("/api/v1/inventory"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cursorInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.cursorInfo.sort").value("skuCode,asc"));

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(inventoryQueryUseCase).getInventories(any(InventorySearchCondition.class), captor.capture(), any());
        assertThat(captor.getValue().first()).isTrue();
        assertThat(captor.getValue().size()).isEqualTo(20);
        assertThat(captor.getValue().sortLabel()).isEqualTo("skuCode,asc");
    }

    @Test
    @DisplayName("SKU별 재고 목록의 허용되지 않은 sort 필드, 범위를 벗어난 size, 잘못된 cursor는 400을 반환한다")
    void inventories_invalidPaging() throws Exception {
        mockMvc.perform(get("/api/v1/inventory").param("sort", "unknown,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/v1/inventory").param("sort", "skuName,up"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/inventory").param("size", "101"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/inventory").param("cursor", "not-a-cursor"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(inventoryQueryUseCase);
    }

    @Test
    @DisplayName("구역별 재고 목록은 size·sort·cursor를 커서 조건으로 넘기고 cursorInfo를 담아 반환한다")
    void inventoriesBySection_paging() throws Exception {
        CursorCondition base = CursorCondition.of(5, "skuName,asc", null, InventoryController.SECTION_SORT);
        String cursor = CursorResult.of(List.of("x"), List.of(List.<Object>of("상품A", 5L, 9L)), true, base).nextCursor();
        when(inventoryQueryUseCase.getInventoriesBySection(any(InventorySectionSearchCondition.class), any(), any()))
                .thenReturn(new CursorResult<>(List.of(), 5, "skuName,asc", "next-c", "prev-c"));

        mockMvc.perform(get("/api/v1/inventory/by-section").param("size", "5").param("sort", "skuName,asc").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.pageInfo").doesNotExist())
                .andExpect(jsonPath("$.data.cursorInfo.size").value(5))
                .andExpect(jsonPath("$.data.cursorInfo.sort").value("skuName,asc"))
                .andExpect(jsonPath("$.data.cursorInfo.nextCursor").value("next-c"))
                .andExpect(jsonPath("$.data.cursorInfo.prevCursor").value("prev-c"));

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(inventoryQueryUseCase).getInventoriesBySection(any(InventorySectionSearchCondition.class), captor.capture(), any());
        assertThat(captor.getValue().size()).isEqualTo(5);
        assertThat(captor.getValue().orders()).extracting(SortOrder::property).containsExactly("s.name", "ws.sectionId", "s.skuId");
        assertThat(captor.getValue().orders()).extracting(SortOrder::direction).containsOnly(SortDirection.ASC);
        assertThat(captor.getValue().after()).containsExactly("상품A", 5L, 9L);
    }

    @Test
    @DisplayName("구역별 재고 목록은 size·sort·cursor를 생략하면 첫 페이지, 20건, 기본 정렬(warehouseId,asc)이다")
    void inventoriesBySection_defaultPaging() throws Exception {
        when(inventoryQueryUseCase.getInventoriesBySection(any(InventorySectionSearchCondition.class), any(), any()))
                .thenReturn(new CursorResult<>(List.of(), 20, "warehouseId,asc", null, null));

        mockMvc.perform(get("/api/v1/inventory/by-section"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cursorInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.cursorInfo.sort").value("warehouseId,asc"));

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(inventoryQueryUseCase).getInventoriesBySection(any(InventorySectionSearchCondition.class), captor.capture(), any());
        assertThat(captor.getValue().first()).isTrue();
        assertThat(captor.getValue().size()).isEqualTo(20);
        assertThat(captor.getValue().sortLabel()).isEqualTo("warehouseId,asc");
    }

    @Test
    @DisplayName("구역별 재고 목록의 허용되지 않은 sort 필드, 범위를 벗어난 size, 잘못된 cursor는 400을 반환한다")
    void inventoriesBySection_invalidPaging() throws Exception {
        mockMvc.perform(get("/api/v1/inventory/by-section").param("sort", "unknown,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/v1/inventory/by-section").param("sort", "skuName,up"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/inventory/by-section").param("size", "101"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/inventory/by-section").param("cursor", "not-a-cursor"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(inventoryQueryUseCase);
    }

    @Test
    @DisplayName("로트별 재고 목록은 size·sort·cursor를 커서 조건으로 넘기고 cursorInfo를 담아 반환한다")
    void inventoriesByLot_paging() throws Exception {
        CursorCondition base = CursorCondition.of(5, "lotNumber,asc", null, InventoryController.LOT_VIEW_SORT);
        String cursor = CursorResult.of(List.of("x"), List.of(List.<Object>of("LOT-009", 9L)), true, base).nextCursor();
        when(inventoryQueryUseCase.searchInventoriesByLot(any(InventoryLotSearchCondition.class), any(), any()))
                .thenReturn(new CursorResult<>(List.of(), 5, "lotNumber,asc", "next-c", "prev-c"));

        mockMvc.perform(get("/api/v1/inventory/by-lot").param("size", "5").param("sort", "lotNumber,asc")
                        .param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.pageInfo").doesNotExist())
                .andExpect(jsonPath("$.data.cursorInfo.size").value(5))
                .andExpect(jsonPath("$.data.cursorInfo.sort").value("lotNumber,asc"))
                .andExpect(jsonPath("$.data.cursorInfo.hasNext").value(true))
                .andExpect(jsonPath("$.data.cursorInfo.hasPrev").value(true))
                .andExpect(jsonPath("$.data.cursorInfo.nextCursor").value("next-c"))
                .andExpect(jsonPath("$.data.cursorInfo.prevCursor").value("prev-c"));

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(inventoryQueryUseCase).searchInventoriesByLot(any(InventoryLotSearchCondition.class), captor.capture(), any());
        CursorCondition condition = captor.getValue();
        assertThat(condition.size()).isEqualTo(5);
        assertThat(condition.orders()).extracting(SortOrder::property).containsExactly("l.lotNumber", "il.inventoryLotId");
        assertThat(condition.orders()).extracting(SortOrder::direction).containsOnly(SortDirection.ASC);
        assertThat(condition.after()).containsExactly("LOT-009", 9L);
        assertThat(condition.backward()).isFalse();
    }

    @Test
    @DisplayName("로트별 재고 목록은 size·sort·cursor를 생략하면 첫 페이지, 20건, 기본 정렬(expiryDate,asc)이다")
    void inventoriesByLot_defaultPaging() throws Exception {
        when(inventoryQueryUseCase.searchInventoriesByLot(any(InventoryLotSearchCondition.class), any(), any()))
                .thenReturn(new CursorResult<>(List.of(), 20, "expiryDate,asc", null, null));

        mockMvc.perform(get("/api/v1/inventory/by-lot"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cursorInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.cursorInfo.hasPrev").value(false))
                .andExpect(jsonPath("$.data.cursorInfo.nextCursor").isEmpty())
                .andExpect(jsonPath("$.data.cursorInfo.sort").value("expiryDate,asc"));

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(inventoryQueryUseCase).searchInventoriesByLot(any(InventoryLotSearchCondition.class), captor.capture(), any());
        assertThat(captor.getValue().first()).isTrue();
        assertThat(captor.getValue().size()).isEqualTo(20);
        assertThat(captor.getValue().sortLabel()).isEqualTo("expiryDate,asc");
    }

    @Test
    @DisplayName("로트별 재고 목록의 허용되지 않은 sort 필드와 범위를 벗어난 page·size는 400을 반환한다")
    void inventoriesByLot_invalidPaging() throws Exception {
        mockMvc.perform(get("/api/v1/inventory/by-lot").param("sort", "unknown,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/v1/inventory/by-lot").param("sort", "lotNumber,up"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/inventory/by-lot").param("size", "101"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/inventory/by-lot").param("cursor", "not-a-cursor"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        // 다른 정렬로 만든 커서는 거절한다
        CursorCondition byLotNumber = CursorCondition.of(5, "lotNumber,asc", null, InventoryController.LOT_VIEW_SORT);
        String lotNumberCursor = CursorResult.of(List.of("x"), List.of(List.<Object>of("LOT-009", 9L)), true, byLotNumber)
                .nextCursor();
        mockMvc.perform(get("/api/v1/inventory/by-lot").param("sort", "skuCode,asc").param("cursor", lotNumberCursor))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(inventoryQueryUseCase);
    }

    @Test
    @DisplayName("재고 이력 목록은 size·sort·cursor를 커서 조건으로 넘기고 cursorInfo를 담아 반환한다")
    void transactions_cursorPaging() throws Exception {
        CursorCondition oldest = CursorCondition.of(5, "createdAt,asc", null, InventoryController.TRANSACTION_SORT);
        String next = CursorResult.of(List.of("x"), List.of(List.<Object>of(LocalDateTime.of(2026, 10, 2, 0, 0), 9L)), true, oldest)
                .nextCursor();
        when(inventoryQueryUseCase.getTransactions(any(InventoryTransactionSearchCondition.class), any(), any()))
                .thenReturn(new CursorResult<>(List.of(), 5, "createdAt,asc", next, null));

        mockMvc.perform(get("/api/v1/inventory/transactions").param("size", "5").param("sort", "createdAt,asc")
                        .param("cursor", next))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.pageInfo").doesNotExist())
                .andExpect(jsonPath("$.data.cursorInfo.size").value(5))
                .andExpect(jsonPath("$.data.cursorInfo.sort").value("createdAt,asc"))
                .andExpect(jsonPath("$.data.cursorInfo.hasNext").value(true))
                .andExpect(jsonPath("$.data.cursorInfo.nextCursor").value(next));

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(inventoryQueryUseCase).getTransactions(any(InventoryTransactionSearchCondition.class), captor.capture(), any());
        CursorCondition cursor = captor.getValue();
        assertThat(cursor.size()).isEqualTo(5);
        assertThat(cursor.first()).isFalse();
        assertThat(cursor.orders()).extracting(SortOrder::property).containsExactly("t.createdAt", "t.transactionId");
        assertThat(cursor.orders()).extracting(SortOrder::direction).containsOnly(SortDirection.ASC);
    }

    @Test
    @DisplayName("재고 이력 목록은 size·sort·cursor를 생략하면 첫 페이지, 20건, 기본 정렬(createdAt,desc)이다")
    void transactions_defaultPaging() throws Exception {
        when(inventoryQueryUseCase.getTransactions(any(InventoryTransactionSearchCondition.class), any(), any()))
                .thenReturn(TestPages.cursorResultOf(List.of()));

        mockMvc.perform(get("/api/v1/inventory/transactions")).andExpect(status().isOk());

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(inventoryQueryUseCase).getTransactions(any(InventoryTransactionSearchCondition.class), captor.capture(), any());
        assertThat(captor.getValue().first()).isTrue();
        assertThat(captor.getValue().size()).isEqualTo(20);
        assertThat(captor.getValue().sortLabel()).isEqualTo("createdAt,desc");
    }

    @Test
    @DisplayName("재고 이력 목록의 허용되지 않은 sort 필드, 범위를 벗어난 size, 읽을 수 없는 cursor는 400을 반환한다")
    void transactions_invalidPaging() throws Exception {
        mockMvc.perform(get("/api/v1/inventory/transactions").param("sort", "unknown,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/v1/inventory/transactions").param("sort", "createdAt,up"))
                .andExpect(status().isBadRequest());
        // 기간 안의 이력을 모두 읽는 정렬은 받지 않는다
        for (String field : List.of("transactionType", "quantityDelta", "skuCode", "sectionCode", "lotNumber", "referenceType")) {
            mockMvc.perform(get("/api/v1/inventory/transactions").param("sort", field + ",asc"))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(get("/api/v1/inventory/transactions").param("size", "101"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/inventory/transactions").param("cursor", "not-a-cursor"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(inventoryQueryUseCase);
    }
}
