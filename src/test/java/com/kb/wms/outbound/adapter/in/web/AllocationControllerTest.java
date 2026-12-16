package com.kb.wms.outbound.adapter.in.web;

import static com.kb.wms.common.security.TestAuth.as;
import static com.kb.wms.common.security.TestAuth.signInAsHqAdmin;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.kb.wms.common.paging.TestPages;
import com.kb.wms.common.paging.SortOrder;
import com.kb.wms.common.paging.SortDirection;
import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.CursorResult;
import com.kb.wms.common.exception.BusinessException;
import com.kb.wms.common.security.UserRole;
import com.kb.wms.outbound.application.port.in.StockAllocationUseCase;
import com.kb.wms.outbound.application.port.in.command.StockAllocateCommand;
import com.kb.wms.outbound.application.port.in.command.StockAllocationReleaseCommand;
import com.kb.wms.outbound.application.port.in.query.StockAllocationSearchCondition;
import com.kb.wms.outbound.application.port.in.result.StockAllocateResult;
import com.kb.wms.outbound.application.port.in.result.StockAllocationDetail;
import com.kb.wms.outbound.application.port.in.result.StockAllocationReleaseResult;
import com.kb.wms.outbound.application.port.in.result.StockAllocationShortage;
import com.kb.wms.outbound.application.port.in.result.StockAllocationSummary;
import com.kb.wms.outbound.application.port.in.result.StockAllocationView;
import com.kb.wms.outbound.domain.enums.AllocationStatus;
import com.kb.wms.outbound.exception.OutboundErrorCode;

@WebMvcTest(AllocationController.class)
@AutoConfigureMockMvc(addFilters = false)
class AllocationControllerTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 5, 14, 0);

    @Autowired MockMvc mockMvc;
    @MockitoBean StockAllocationUseCase useCase;

    @BeforeEach
    void signIn() {
        signInAsHqAdmin();
    }

    /** 처리 사용자 ID만 지정한 요청 주체. 서비스는 목이라 역할·범위 검사는 서비스 테스트에서 확인한다. */
    private static RequestPostProcessor user(long userId) {
        return as(UserRole.HQ_ADMIN, userId, java.util.List.of(), java.util.List.of());
    }

    private StockAllocationSummary summary() {
        return new StockAllocationSummary(500L, 3L, "SO-20261005-0001", 31L, 2L, 5L, "SKU-A", "상품 A", 900L, 9L,
                "LOT-A", LocalDate.of(2026, 12, 31), 4L, "A-01", 3L, 0L, AllocationStatus.ALLOCATED, NOW, null);
    }

    @Test
    @DisplayName("할당 생성은 201과 items를 반환하고 userId를 넘긴다")
    void allocate() throws Exception {
        when(useCase.allocate(any(StockAllocateCommand.class), any()))
                .thenReturn(new StockAllocateResult(3L, "SO-20261005-0001", List.of(summary()),
                        List.of(new StockAllocationShortage(6L, 10L, 4L, 6L))));

        mockMvc.perform(post("/api/v1/allocations").with(user(9L))
                        .contentType(MediaType.APPLICATION_JSON).content("{ \"storeOrderId\": 3 }"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.orderNo").value("SO-20261005-0001"))
                .andExpect(jsonPath("$.data.items[0].allocationId").value(500))
                .andExpect(jsonPath("$.data.items[0].status").value("ALLOCATED"))
                .andExpect(jsonPath("$.data.items[0].releasedAt").doesNotExist())
                .andExpect(jsonPath("$.data.shortages[0].skuId").value(6))
                .andExpect(jsonPath("$.data.shortages[0].requestedQuantity").value(10))
                .andExpect(jsonPath("$.data.shortages[0].allocatedQuantity").value(4))
                .andExpect(jsonPath("$.data.shortages[0].shortageQuantity").value(6));

        ArgumentCaptor<StockAllocateCommand> captor = ArgumentCaptor.forClass(StockAllocateCommand.class);
        verify(useCase).allocate(captor.capture(), any());
        assertThat(captor.getValue().storeOrderId()).isEqualTo(3L);
        assertThat(captor.getValue().userId()).isEqualTo(9L);
        assertThat(captor.getValue().skuIds()).isNull();
    }

    @Test
    @DisplayName("skuIds를 주면 커맨드로 넘기고, 빈 배열·null 원소는 400")
    void allocateWithSkuIds() throws Exception {
        when(useCase.allocate(any(StockAllocateCommand.class), any()))
                .thenReturn(new StockAllocateResult(3L, "SO-20261005-0001", List.of(summary()), List.of()));

        mockMvc.perform(post("/api/v1/allocations").with(user(9L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"storeOrderId\": 3, \"skuIds\": [5, 6] }"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.shortages").isEmpty());

        ArgumentCaptor<StockAllocateCommand> captor = ArgumentCaptor.forClass(StockAllocateCommand.class);
        verify(useCase).allocate(captor.capture(), any());
        assertThat(captor.getValue().skuIds()).containsExactly(5L, 6L);

        mockMvc.perform(post("/api/v1/allocations").with(user(9L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"storeOrderId\": 3, \"skuIds\": [] }"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mockMvc.perform(post("/api/v1/allocations").with(user(9L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"storeOrderId\": 3, \"skuIds\": [5, null] }"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        verifyNoMoreInteractions(useCase);
    }

    @Test
    @DisplayName("할당 생성 발주 ID 누락은 400, 재고 부족은 409 INSUFFICIENT_STOCK")
    void allocateErrors() throws Exception {
        mockMvc.perform(post("/api/v1/allocations").with(user(9L))
                        .contentType(MediaType.APPLICATION_JSON).content("{ }"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        verifyNoInteractions(useCase);

        when(useCase.allocate(any(StockAllocateCommand.class), any()))
                .thenThrow(new BusinessException(OutboundErrorCode.INSUFFICIENT_STOCK));
        mockMvc.perform(post("/api/v1/allocations").with(user(9L))
                        .contentType(MediaType.APPLICATION_JSON).content("{ \"storeOrderId\": 3 }"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_STOCK"));
    }

    @Test
    @DisplayName("목록은 data.items와 필터를 전달하고 잘못된 status는 400")
    void list() throws Exception {
        when(useCase.searchAllocations(any(StockAllocationSearchCondition.class), any(), any()))
                .thenReturn(TestPages.cursorResultOf(List.of(summary())));

        mockMvc.perform(get("/api/v1/allocations").param("storeOrderId", "3").param("status", "ALLOCATED")
                        .param("keyword", "LOT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].allocationId").value(500));

        ArgumentCaptor<StockAllocationSearchCondition> captor =
                ArgumentCaptor.forClass(StockAllocationSearchCondition.class);
        verify(useCase).searchAllocations(captor.capture(), any(), any());
        assertThat(captor.getValue().storeOrderId()).isEqualTo(3L);
        assertThat(captor.getValue().status()).isEqualTo(AllocationStatus.ALLOCATED);
        assertThat(captor.getValue().keyword()).isEqualTo("LOT");

        mockMvc.perform(get("/api/v1/allocations").param("status", "NOPE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("상세는 outboundId와 allocatedByName을 담고, 없는 할당은 404")
    void detail() throws Exception {
        StockAllocationView view = new StockAllocationView(500L, AllocationStatus.ALLOCATED, 3L, 0L, NOW, 9L,
                "김작성", null, 3L, "SO-20261005-0001", 1L, "강남점", 2L, 31L, 5L, 5L, "SKU-A", "상품 A", 900L, 9L, "LOT-A",
                LocalDate.of(2026, 12, 31), 4L, "A-01", "A-01 구역");
        when(useCase.getAllocation(eq(500L), any())).thenReturn(new StockAllocationDetail(view, 7L));
        when(useCase.getAllocation(eq(999L), any())).thenThrow(new BusinessException(OutboundErrorCode.ALLOCATION_NOT_FOUND));

        mockMvc.perform(get("/api/v1/allocations/500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outboundId").value(7))
                .andExpect(jsonPath("$.data.allocatedByName").value("김작성"))
                .andExpect(jsonPath("$.data.storeName").value("강남점"));
        mockMvc.perform(get("/api/v1/allocations/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("ALLOCATION_NOT_FOUND"));
    }

    @Test
    @DisplayName("해제는 사유를 넘기고 inventory를 반환, 사유 누락은 400, 출고 연결은 409")
    void release() throws Exception {
        when(useCase.release(eq(new StockAllocationReleaseCommand(500L, "사유", 9L)), any())).thenReturn(
                new StockAllocationReleaseResult(500L, AllocationStatus.RELEASED, 3L, NOW, 900L, 50L, 0L, 50L));
        when(useCase.release(eq(new StockAllocationReleaseCommand(501L, "사유", 9L)), any()))
                .thenThrow(new BusinessException(OutboundErrorCode.ALLOCATION_IN_OUTBOUND));

        mockMvc.perform(patch("/api/v1/allocations/500/release").with(user(9L))
                        .contentType(MediaType.APPLICATION_JSON).content("{ \"reason\": \"사유\" }"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RELEASED"))
                .andExpect(jsonPath("$.data.inventory.availableQuantity").value(50));
        mockMvc.perform(patch("/api/v1/allocations/500/release").with(user(9L))
                        .contentType(MediaType.APPLICATION_JSON).content("{ }"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch("/api/v1/allocations/501/release").with(user(9L))
                        .contentType(MediaType.APPLICATION_JSON).content("{ \"reason\": \"사유\" }"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ALLOCATION_IN_OUTBOUND"));
    }

    @Test
    @DisplayName("할당 목록은 size·sort·cursor를 커서 조건으로 넘기고 cursorInfo를 담아 반환한다")
    void list_paging() throws Exception {
        CursorCondition base = CursorCondition.of(5, "skuCode,asc", null, AllocationController.LIST_SORT);
        String cursor = CursorResult.of(List.of("x"), List.of(List.<Object>of("SKU-009", 9L)), true, base).nextCursor();
        when(useCase.searchAllocations(any(StockAllocationSearchCondition.class), any(), any()))
                .thenReturn(new CursorResult<>(List.of(), 5, "skuCode,asc", "next-c", "prev-c"));

        mockMvc.perform(get("/api/v1/allocations").param("size", "5").param("sort", "skuCode,asc").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.pageInfo").doesNotExist())
                .andExpect(jsonPath("$.data.cursorInfo.size").value(5))
                .andExpect(jsonPath("$.data.cursorInfo.sort").value("skuCode,asc"))
                .andExpect(jsonPath("$.data.cursorInfo.nextCursor").value("next-c"))
                .andExpect(jsonPath("$.data.cursorInfo.prevCursor").value("prev-c"));

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(useCase).searchAllocations(any(StockAllocationSearchCondition.class), captor.capture(), any());
        CursorCondition condition = captor.getValue();
        assertThat(condition.size()).isEqualTo(5);
        assertThat(condition.orders()).extracting(SortOrder::property).containsExactly("k.skuCode", "a.allocationId");
        assertThat(condition.orders()).extracting(SortOrder::direction).containsOnly(SortDirection.ASC);
        assertThat(condition.after()).containsExactly("SKU-009", 9L);
    }

    @Test
    @DisplayName("할당 목록은 size·sort·cursor를 생략하면 첫 페이지, 20건, 기본 정렬(allocatedAt,desc)이다")
    void list_defaultPaging() throws Exception {
        when(useCase.searchAllocations(any(StockAllocationSearchCondition.class), any(), any()))
                .thenReturn(new CursorResult<>(List.of(), 20, "allocatedAt,desc", null, null));

        mockMvc.perform(get("/api/v1/allocations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cursorInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.cursorInfo.sort").value("allocatedAt,desc"));

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(useCase).searchAllocations(any(StockAllocationSearchCondition.class), captor.capture(), any());
        assertThat(captor.getValue().first()).isTrue();
        assertThat(captor.getValue().size()).isEqualTo(20);
        assertThat(captor.getValue().sortLabel()).isEqualTo("allocatedAt,desc");
    }

    @Test
    @DisplayName("할당 목록의 허용되지 않은 sort 필드, 범위를 벗어난 size, 읽을 수 없는 cursor는 400을 반환한다")
    void list_invalidPaging() throws Exception {
        mockMvc.perform(get("/api/v1/allocations").param("sort", "unknown,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/v1/allocations").param("sort", "skuCode,up"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/allocations").param("size", "101"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/allocations").param("cursor", "not-a-cursor"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(useCase);
    }
}
