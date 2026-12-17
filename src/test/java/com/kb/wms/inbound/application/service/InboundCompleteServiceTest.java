package com.kb.wms.inbound.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.kb.wms.common.exception.BusinessException;
import com.kb.wms.common.exception.ErrorCode;
import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.common.security.UserRole;
import com.kb.wms.inbound.application.port.in.result.InboundCompleteResult;
import com.kb.wms.inbound.application.port.out.InboundMonthlySummaryRepository;
import com.kb.wms.inbound.application.port.out.InboundRepository;
import com.kb.wms.inbound.application.port.out.InboundStockPort.ReceivedStock;
import com.kb.wms.inbound.application.port.out.InboundStockPort.StockQuality;
import com.kb.wms.inbound.application.port.out.InboundStockPort.StockReceipt;
import com.kb.wms.inbound.application.port.out.InboundStockPort;
import com.kb.wms.inbound.application.port.out.PurchaseOrderRepository;
import com.kb.wms.inbound.application.port.out.SupplierOrderRepository;
import com.kb.wms.inbound.domain.entity.Inbound;
import com.kb.wms.inbound.domain.entity.InboundLine;
import com.kb.wms.inbound.domain.entity.PurchaseOrder;
import com.kb.wms.inbound.domain.entity.PurchaseOrderLine;
import com.kb.wms.inbound.domain.entity.SupplierOrder;
import com.kb.wms.inbound.domain.enums.InboundHistoryEntityType;
import com.kb.wms.inbound.domain.enums.InboundStatus;
import com.kb.wms.inbound.domain.enums.PurchaseOrderLineStatus;
import com.kb.wms.inbound.domain.enums.PurchaseOrderStatus;
import com.kb.wms.inbound.domain.enums.SupplierOrderStatus;
import com.kb.wms.inbound.exception.InboundErrorCode;
import com.kb.wms.inbound.exception.PurchaseOrderErrorCode;
import com.kb.wms.inbound.exception.SupplierOrderErrorCode;
import com.kb.wms.inventory.exception.InventoryErrorCode;
import com.kb.wms.statushistory.application.port.in.StatusHistoryUseCase;

@ExtendWith(MockitoExtension.class)
class InboundCompleteServiceTest {

    private static final AuthenticatedUser ACTOR =
            new AuthenticatedUser(5L, UserRole.WAREHOUSE_MANAGER, List.of(1L), List.of());
    private static final long USER = 5L;

    @Mock
    private InboundRepository inboundRepository;

    @Mock
    private PurchaseOrderRepository purchaseOrderRepository;

    @Mock
    private SupplierOrderRepository supplierOrderRepository;

    @Mock
    private InboundStockPort inboundStockPort;

    @Mock
    private StatusHistoryUseCase statusHistoryUseCase;

    @Mock
    private InboundMonthlySummaryRepository monthlySummaryRepository;

    @InjectMocks
    private InboundCompleteService inboundCompleteService;

    // ---------- fixtures ----------

    private static Inbound inbound(InboundStatus status) {
        return Inbound.builder()
                .inboundId(7L)
                .inboundNo("IB-20261002-0001")
                .purchaseOrderId(4L)
                .supplierOrderId(8L)
                .warehouseId(1L)
                .status(status)
                .build();
    }

    private static PurchaseOrder purchaseOrder(PurchaseOrderStatus status) {
        return PurchaseOrder.builder()
                .purchaseOrderId(4L)
                .purchaseOrderNo("PO-20261002-0001")
                .warehouseId(1L)
                .status(status)
                .build();
    }

    private static SupplierOrder supplierOrder(Long id, SupplierOrderStatus status) {
        return SupplierOrder.builder()
                .supplierOrderId(id)
                .supplierOrderNo("SO-20261002-000" + id)
                .purchaseOrderId(4L)
                .supplierId(3L)
                .status(status)
                .build();
    }

    private static PurchaseOrderLine purchaseOrderLine(Long id, long expected, long received,
                                                       PurchaseOrderLineStatus status) {
        return PurchaseOrderLine.builder()
                .purchaseOrderLineId(id)
                .purchaseOrderId(4L)
                .supplierId(3L)
                .supplierOrderId(8L)
                .skuId(id)
                .expectedQuantity(expected)
                .receivedQuantity(received)
                .orderedUnitPrice(BigDecimal.valueOf(60000))
                .lineAmount(BigDecimal.valueOf(60000).multiply(BigDecimal.valueOf(expected)))
                .status(status)
                .build();
    }

    private static InboundLine inboundLine(Long id, Long purchaseOrderLineId, Long lotId, long accepted,
                                           long defective, Long acceptedSectionId, Long defectSectionId) {
        return InboundLine.builder()
                .inboundLineId(id)
                .inboundId(7L)
                .purchaseOrderLineId(purchaseOrderLineId)
                .lotId(lotId)
                .acceptedSectionId(acceptedSectionId)
                .defectSectionId(defectSectionId)
                .receivedQuantity(accepted + defective)
                .acceptedQuantity(accepted)
                .defectiveQuantity(defective)
                .receivedUnitPrice(BigDecimal.valueOf(60000))
                .build();
    }

    private static void assertError(ThrowingCallable call, String errorCodeName) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCodeName())
                .isEqualTo(errorCodeName);
    }

    private void givenInspectingInbound(InboundLine... lines) {
        when(inboundRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(inbound(InboundStatus.INSPECTING)));
        when(inboundRepository.findLinesByInboundId(7L)).thenReturn(List.of(lines));
    }

    /** 입고의 공급처 발주서(8L, ISSUED)만 있는 발주. 라인은 그 발주서에 연결된 라인이다. */
    private void givenPurchaseOrder(PurchaseOrderStatus status, PurchaseOrderLine... lines) {
        givenPurchaseOrder(status, List.of(supplierOrder(8L, SupplierOrderStatus.ISSUED)), lines);
    }

    private void givenPurchaseOrder(PurchaseOrderStatus status, List<SupplierOrder> supplierOrders,
                                    PurchaseOrderLine... lines) {
        when(purchaseOrderRepository.findByIdForUpdate(4L)).thenReturn(Optional.of(purchaseOrder(status)));
        when(supplierOrderRepository.findByPurchaseOrderIdForUpdate(4L)).thenReturn(supplierOrders);
        when(purchaseOrderRepository.findLinesBySupplierOrderIdForUpdate(8L)).thenReturn(List.of(lines));
    }

    private void stubSaves() {
        when(inboundRepository.save(any(Inbound.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(purchaseOrderRepository.saveLines(anyList())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(supplierOrderRepository.save(any(SupplierOrder.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    // ---------- 성공 ----------

    @Test
    @DisplayName("부분 입고 완료: 합격·불량을 각 구역 재고로 반영하고 발주 항목은 PARTIALLY_RECEIVED, 발주는 CONFIRMED를 유지한다")
    void complete_partial() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 58, 2, 2L, 9L));
        givenPurchaseOrder(PurchaseOrderStatus.CONFIRMED,
                purchaseOrderLine(11L, 100, 0, PurchaseOrderLineStatus.REQUESTED));
        when(inboundStockPort.receive(anyLong(), anyLong(), anyList())).thenReturn(List.of(
                new ReceivedStock(2L, 31L, StockQuality.AVAILABLE, 101L), new ReceivedStock(9L, 31L, StockQuality.DEFECTIVE, 105L)));
        stubSaves();

        InboundCompleteResult result = inboundCompleteService.completeInbound(7L, ACTOR);

        ArgumentCaptor<List<StockReceipt>> receipts = ArgumentCaptor.forClass(List.class);
        verify(inboundStockPort).receive(org.mockito.ArgumentMatchers.eq(7L),
                org.mockito.ArgumentMatchers.eq(USER), receipts.capture());
        assertThat(receipts.getValue()).containsExactly(
                new StockReceipt(2L, 31L, StockQuality.AVAILABLE, 58L), new StockReceipt(9L, 31L, StockQuality.DEFECTIVE, 2L));

        assertThat(result.inbound().getStatus()).isEqualTo(InboundStatus.COMPLETED);
        assertThat(result.inbound().getReceivedBy()).isEqualTo(USER);
        assertThat(result.inbound().getReceivedAt()).isNotNull();
        assertThat(result.inventory()).containsExactly(
                new InboundCompleteResult.ReflectedInventory(21L, 101L, 58L, 105L, 2L));
        assertThat(result.purchaseOrderLines()).containsExactly(new InboundCompleteResult.PurchaseOrderLineProgress(
                11L, 100L, 60L, PurchaseOrderLineStatus.PARTIALLY_RECEIVED));
        assertThat(result.supplierOrderId()).isEqualTo(8L);
        assertThat(result.supplierOrderStatus()).isEqualTo(SupplierOrderStatus.PARTIALLY_RECEIVED);
        assertThat(result.purchaseOrderId()).isEqualTo(4L);
        assertThat(result.purchaseOrderStatus()).isEqualTo(PurchaseOrderStatus.CONFIRMED);
        verify(purchaseOrderRepository, never()).save(any(PurchaseOrder.class));
        // 완료 달의 창고 합계에 입고 수량(합격 58 + 불량 2)을 더한다
        verify(monthlySummaryRepository).addCompleted(
                YearMonth.from(result.inbound().getReceivedAt()), 1L, 60L);
    }

    @Test
    @DisplayName("발주서의 모든 항목이 전량 입고되고 다른 발주서가 없으면 발주서와 발주가 COMPLETED가 된다")
    void complete_allLinesDone_completesPurchaseOrder() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 60, 0, 2L, null));
        givenPurchaseOrder(PurchaseOrderStatus.CONFIRMED,
                purchaseOrderLine(11L, 60, 0, PurchaseOrderLineStatus.REQUESTED),
                purchaseOrderLine(12L, 10, 10, PurchaseOrderLineStatus.COMPLETED));
        when(inboundStockPort.receive(anyLong(), anyLong(), anyList()))
                .thenReturn(List.of(new ReceivedStock(2L, 31L, StockQuality.AVAILABLE, 101L)));
        stubSaves();
        when(purchaseOrderRepository.save(any(PurchaseOrder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        InboundCompleteResult result = inboundCompleteService.completeInbound(7L, ACTOR);

        assertThat(result.purchaseOrderLines()).containsExactly(new InboundCompleteResult.PurchaseOrderLineProgress(
                11L, 60L, 60L, PurchaseOrderLineStatus.COMPLETED));
        assertThat(result.supplierOrderStatus()).isEqualTo(SupplierOrderStatus.COMPLETED);
        assertThat(result.purchaseOrderStatus()).isEqualTo(PurchaseOrderStatus.COMPLETED);
        verify(purchaseOrderRepository).save(any(PurchaseOrder.class));
    }

    @Test
    @DisplayName("다른 공급처 발주서가 아직 진행 중이면 이 발주서만 COMPLETED가 되고 발주는 CONFIRMED를 유지한다")
    void complete_otherSupplierOrderInProgress_keepsPurchaseOrderConfirmed() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 60, 0, 2L, null));
        givenPurchaseOrder(PurchaseOrderStatus.CONFIRMED,
                List.of(supplierOrder(8L, SupplierOrderStatus.ISSUED),
                        supplierOrder(9L, SupplierOrderStatus.PARTIALLY_RECEIVED)),
                purchaseOrderLine(11L, 60, 0, PurchaseOrderLineStatus.REQUESTED));
        when(inboundStockPort.receive(anyLong(), anyLong(), anyList()))
                .thenReturn(List.of(new ReceivedStock(2L, 31L, StockQuality.AVAILABLE, 101L)));
        stubSaves();

        InboundCompleteResult result = inboundCompleteService.completeInbound(7L, ACTOR);

        assertThat(result.supplierOrderStatus()).isEqualTo(SupplierOrderStatus.COMPLETED);
        assertThat(result.purchaseOrderStatus()).isEqualTo(PurchaseOrderStatus.CONFIRMED);
        verify(purchaseOrderRepository, never()).save(any(PurchaseOrder.class));
    }

    @Test
    @DisplayName("다른 발주서가 이미 완료됐다면 마지막 발주서 완료로 발주도 COMPLETED가 된다")
    void complete_lastSupplierOrder_completesPurchaseOrder() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 60, 0, 2L, null));
        givenPurchaseOrder(PurchaseOrderStatus.CONFIRMED,
                List.of(supplierOrder(8L, SupplierOrderStatus.PARTIALLY_RECEIVED),
                        supplierOrder(9L, SupplierOrderStatus.COMPLETED)),
                purchaseOrderLine(11L, 60, 0, PurchaseOrderLineStatus.REQUESTED));
        when(inboundStockPort.receive(anyLong(), anyLong(), anyList()))
                .thenReturn(List.of(new ReceivedStock(2L, 31L, StockQuality.AVAILABLE, 101L)));
        stubSaves();
        when(purchaseOrderRepository.save(any(PurchaseOrder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        InboundCompleteResult result = inboundCompleteService.completeInbound(7L, ACTOR);

        assertThat(result.supplierOrderStatus()).isEqualTo(SupplierOrderStatus.COMPLETED);
        assertThat(result.purchaseOrderStatus()).isEqualTo(PurchaseOrderStatus.COMPLETED);
    }

    @Test
    @DisplayName("전량 입고된 항목이 있어도 다른 항목이 남았으면 발주서는 PARTIALLY_RECEIVED, 발주는 CONFIRMED를 유지한다")
    void complete_otherLinePending_keepsPurchaseOrderConfirmed() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 60, 0, 2L, null));
        givenPurchaseOrder(PurchaseOrderStatus.CONFIRMED,
                purchaseOrderLine(11L, 60, 0, PurchaseOrderLineStatus.REQUESTED),
                purchaseOrderLine(12L, 10, 0, PurchaseOrderLineStatus.REQUESTED));
        when(inboundStockPort.receive(anyLong(), anyLong(), anyList()))
                .thenReturn(List.of(new ReceivedStock(2L, 31L, StockQuality.AVAILABLE, 101L)));
        stubSaves();

        InboundCompleteResult result = inboundCompleteService.completeInbound(7L, ACTOR);

        assertThat(result.supplierOrderStatus()).isEqualTo(SupplierOrderStatus.PARTIALLY_RECEIVED);
        assertThat(result.purchaseOrderStatus()).isEqualTo(PurchaseOrderStatus.CONFIRMED);
        verify(purchaseOrderRepository, never()).save(any(PurchaseOrder.class));
    }

    @Test
    @DisplayName("합격만 있는 항목은 불량 재고를, 불량만 있는 항목은 합격 재고를 반영하지 않는다")
    void complete_onlyOneSideReflected() {
        givenInspectingInbound(
                inboundLine(21L, 11L, 31L, 50, 0, 2L, null),
                inboundLine(22L, 12L, 32L, 0, 5, null, 9L));
        givenPurchaseOrder(PurchaseOrderStatus.CONFIRMED,
                purchaseOrderLine(11L, 100, 0, PurchaseOrderLineStatus.REQUESTED),
                purchaseOrderLine(12L, 100, 0, PurchaseOrderLineStatus.REQUESTED));
        when(inboundStockPort.receive(anyLong(), anyLong(), anyList())).thenReturn(List.of(
                new ReceivedStock(2L, 31L, StockQuality.AVAILABLE, 101L), new ReceivedStock(9L, 32L, StockQuality.DEFECTIVE, 105L)));
        stubSaves();

        InboundCompleteResult result = inboundCompleteService.completeInbound(7L, ACTOR);

        ArgumentCaptor<List<StockReceipt>> receipts = ArgumentCaptor.forClass(List.class);
        verify(inboundStockPort).receive(anyLong(), anyLong(), receipts.capture());
        assertThat(receipts.getValue()).containsExactly(
                new StockReceipt(2L, 31L, StockQuality.AVAILABLE, 50L), new StockReceipt(9L, 32L, StockQuality.DEFECTIVE, 5L));
        assertThat(result.inventory()).containsExactly(
                new InboundCompleteResult.ReflectedInventory(21L, 101L, 50L, null, 0L),
                new InboundCompleteResult.ReflectedInventory(22L, null, 0L, 105L, 5L));
    }

    @Test
    @DisplayName("같은 발주 항목을 나눠 받은 로트는 입고 수량 합계로 누적한다")
    void complete_splitLots_accumulatesSum() {
        givenInspectingInbound(
                inboundLine(21L, 11L, 31L, 40, 0, 2L, null),
                inboundLine(22L, 11L, 32L, 15, 5, 2L, 9L));
        givenPurchaseOrder(PurchaseOrderStatus.CONFIRMED,
                purchaseOrderLine(11L, 100, 10, PurchaseOrderLineStatus.PARTIALLY_RECEIVED));
        when(inboundStockPort.receive(anyLong(), anyLong(), anyList())).thenReturn(List.of(
                new ReceivedStock(2L, 31L, StockQuality.AVAILABLE, 101L), new ReceivedStock(2L, 32L, StockQuality.AVAILABLE, 102L),
                new ReceivedStock(9L, 32L, StockQuality.DEFECTIVE, 105L)));
        stubSaves();

        InboundCompleteResult result = inboundCompleteService.completeInbound(7L, ACTOR);

        assertThat(result.purchaseOrderLines()).containsExactly(new InboundCompleteResult.PurchaseOrderLineProgress(
                11L, 100L, 70L, PurchaseOrderLineStatus.PARTIALLY_RECEIVED));
    }

    // ---------- 실패 ----------

    @Test
    @DisplayName("부분 입고 완료는 입고 이력(INSPECTING → COMPLETED)과 발주서 이력(ISSUED → PARTIALLY_RECEIVED)을 남기고 발주 이력은 남기지 않는다")
    void complete_partial_recordsInboundAndSupplierOrderHistory() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 58, 2, 2L, 9L));
        givenPurchaseOrder(PurchaseOrderStatus.CONFIRMED,
                purchaseOrderLine(11L, 100, 0, PurchaseOrderLineStatus.REQUESTED));
        when(inboundStockPort.receive(anyLong(), anyLong(), anyList())).thenReturn(List.of(
                new ReceivedStock(2L, 31L, StockQuality.AVAILABLE, 101L), new ReceivedStock(9L, 31L, StockQuality.DEFECTIVE, 105L)));
        stubSaves();

        inboundCompleteService.completeInbound(7L, ACTOR);

        verify(statusHistoryUseCase).record(
                InboundHistoryEntityType.INBOUND.name(), 7L, "INSPECTING", "COMPLETED", null, USER);
        verify(statusHistoryUseCase).record(
                InboundHistoryEntityType.SUPPLIER_ORDER.name(), 8L, "ISSUED", "PARTIALLY_RECEIVED", null, USER);
        verify(statusHistoryUseCase, never()).record(
                eq(InboundHistoryEntityType.PURCHASE_ORDER.name()), anyLong(), any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("마지막 입고로 발주가 자동 완료되면 발주서(ISSUED → COMPLETED)와 발주(CONFIRMED → COMPLETED) 상태 이력도 남긴다")
    void complete_final_recordsPurchaseOrderHistory() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 58, 2, 2L, 9L));
        givenPurchaseOrder(PurchaseOrderStatus.CONFIRMED,
                purchaseOrderLine(11L, 60, 0, PurchaseOrderLineStatus.REQUESTED));
        when(inboundStockPort.receive(anyLong(), anyLong(), anyList())).thenReturn(List.of(
                new ReceivedStock(2L, 31L, StockQuality.AVAILABLE, 101L), new ReceivedStock(9L, 31L, StockQuality.DEFECTIVE, 105L)));
        stubSaves();
        when(purchaseOrderRepository.save(any(PurchaseOrder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        inboundCompleteService.completeInbound(7L, ACTOR);

        verify(statusHistoryUseCase).record(
                InboundHistoryEntityType.SUPPLIER_ORDER.name(), 8L, "ISSUED", "COMPLETED", null, USER);
        verify(statusHistoryUseCase).record(
                InboundHistoryEntityType.PURCHASE_ORDER.name(), 4L, "CONFIRMED", "COMPLETED", null, USER);
        verify(statusHistoryUseCase).record(
                InboundHistoryEntityType.INBOUND.name(), 7L, "INSPECTING", "COMPLETED", null, USER);
    }

    @Test
    @DisplayName("입고의 공급처 발주서를 찾을 수 없으면 SUPPLIER_ORDER_NOT_FOUND를 던지고 재고를 건드리지 않는다")
    void complete_supplierOrderNotFound() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 58, 2, 2L, 9L));
        when(purchaseOrderRepository.findByIdForUpdate(4L))
                .thenReturn(Optional.of(purchaseOrder(PurchaseOrderStatus.CONFIRMED)));
        when(supplierOrderRepository.findByPurchaseOrderIdForUpdate(4L))
                .thenReturn(List.of(supplierOrder(9L, SupplierOrderStatus.ISSUED)));

        assertError(() -> inboundCompleteService.completeInbound(7L, ACTOR),
                SupplierOrderErrorCode.SUPPLIER_ORDER_NOT_FOUND.name());
        verifyNoInteractions(inboundStockPort);
    }

    @Test
    @DisplayName("공급처 발주서가 진행 중이 아니면 CONFLICT를 던지고 재고를 건드리지 않는다")
    void complete_supplierOrderNotInProgress() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 58, 2, 2L, 9L));
        when(purchaseOrderRepository.findByIdForUpdate(4L))
                .thenReturn(Optional.of(purchaseOrder(PurchaseOrderStatus.CONFIRMED)));
        when(supplierOrderRepository.findByPurchaseOrderIdForUpdate(4L))
                .thenReturn(List.of(supplierOrder(8L, SupplierOrderStatus.CANCELED)));

        assertError(() -> inboundCompleteService.completeInbound(7L, ACTOR), ErrorCode.CONFLICT.name());
        verifyNoInteractions(inboundStockPort);
    }

    @Test
    @DisplayName("없는 입고를 완료하면 INBOUND_NOT_FOUND를 던진다")
    void complete_inboundNotFound() {
        when(inboundRepository.findByIdForUpdate(999L)).thenReturn(Optional.empty());

        assertError(() -> inboundCompleteService.completeInbound(999L, ACTOR),
                InboundErrorCode.INBOUND_NOT_FOUND.name());
    }

    @Test
    @DisplayName("검수 중(INSPECTING)이 아닌 입고는 완료할 수 없고 재고를 건드리지 않는다")
    void complete_notInspecting() {
        for (InboundStatus status : List.of(
                InboundStatus.ARRIVED, InboundStatus.COMPLETED, InboundStatus.CANCELED)) {
            when(inboundRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(inbound(status)));

            assertError(() -> inboundCompleteService.completeInbound(7L, ACTOR), ErrorCode.CONFLICT.name());
        }
        verifyNoInteractions(inboundStockPort, purchaseOrderRepository);
        verify(inboundRepository, never()).save(any(Inbound.class));
    }

    @Test
    @DisplayName("검수 항목이 없으면 INBOUND_HAS_NO_LINES를 던진다")
    void complete_noLines() {
        givenInspectingInbound();

        assertError(() -> inboundCompleteService.completeInbound(7L, ACTOR),
                InboundErrorCode.INBOUND_HAS_NO_LINES.name());
        verifyNoInteractions(inboundStockPort, purchaseOrderRepository);
    }

    @Test
    @DisplayName("합격 수량이 있는데 합격 구역이, 불량 수량이 있는데 불량 구역이 없으면 SECTION_NOT_ASSIGNED를 던진다")
    void complete_sectionNotAssigned() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 58, 2, 2L, null));

        assertError(() -> inboundCompleteService.completeInbound(7L, ACTOR),
                InboundErrorCode.SECTION_NOT_ASSIGNED.name());
        verifyNoInteractions(inboundStockPort, purchaseOrderRepository);

        givenInspectingInbound(inboundLine(21L, 11L, 31L, 58, 2, null, 9L));

        assertError(() -> inboundCompleteService.completeInbound(7L, ACTOR),
                InboundErrorCode.SECTION_NOT_ASSIGNED.name());
        verifyNoInteractions(inboundStockPort, purchaseOrderRepository);
    }

    @Test
    @DisplayName("입고의 발주를 찾을 수 없으면 PURCHASE_ORDER_NOT_FOUND를 던진다")
    void complete_purchaseOrderNotFound() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 58, 2, 2L, 9L));
        when(purchaseOrderRepository.findByIdForUpdate(4L)).thenReturn(Optional.empty());

        assertError(() -> inboundCompleteService.completeInbound(7L, ACTOR),
                PurchaseOrderErrorCode.PURCHASE_ORDER_NOT_FOUND.name());
        verifyNoInteractions(inboundStockPort);
    }

    @Test
    @DisplayName("발주가 확정 상태가 아니면 CONFLICT를 던지고 재고를 건드리지 않는다")
    void complete_purchaseOrderNotConfirmed() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 58, 2, 2L, 9L));
        when(purchaseOrderRepository.findByIdForUpdate(4L))
                .thenReturn(Optional.of(purchaseOrder(PurchaseOrderStatus.CANCELED)));

        assertError(() -> inboundCompleteService.completeInbound(7L, ACTOR), ErrorCode.CONFLICT.name());
        verifyNoInteractions(inboundStockPort);
    }

    @Test
    @DisplayName("입고 수량 합계가 발주 항목 잔여 수량을 넘으면 CONFLICT를 던지고 입고를 완료하지 않는다")
    void complete_exceedsRemaining() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 58, 2, 2L, 9L));
        givenPurchaseOrder(PurchaseOrderStatus.CONFIRMED,
                purchaseOrderLine(11L, 100, 50, PurchaseOrderLineStatus.PARTIALLY_RECEIVED));
        when(inboundStockPort.receive(anyLong(), anyLong(), anyList())).thenReturn(List.of(
                new ReceivedStock(2L, 31L, StockQuality.AVAILABLE, 101L), new ReceivedStock(9L, 31L, StockQuality.DEFECTIVE, 105L)));

        assertError(() -> inboundCompleteService.completeInbound(7L, ACTOR), ErrorCode.CONFLICT.name());
        verify(purchaseOrderRepository, never()).saveLines(anyList());
        verify(inboundRepository, never()).save(any(Inbound.class));
    }

    @Test
    @DisplayName("재고 반영이 실패하면 오류를 그대로 던지고 발주 항목·입고 상태를 바꾸지 않는다")
    void complete_stockFailurePropagates() {
        givenInspectingInbound(inboundLine(21L, 11L, 31L, 58, 2, 2L, 9L));
        givenPurchaseOrder(PurchaseOrderStatus.CONFIRMED,
                purchaseOrderLine(11L, 100, 0, PurchaseOrderLineStatus.REQUESTED));
        when(inboundStockPort.receive(anyLong(), anyLong(), anyList()))
                .thenThrow(new BusinessException(InventoryErrorCode.LOT_NOT_AVAILABLE));

        assertError(() -> inboundCompleteService.completeInbound(7L, ACTOR),
                InventoryErrorCode.LOT_NOT_AVAILABLE.name());
        verify(purchaseOrderRepository, never()).saveLines(anyList());
        verify(purchaseOrderRepository, never()).save(any(PurchaseOrder.class));
        verify(inboundRepository, never()).save(any(Inbound.class));
    }


    @Test
    @DisplayName("입고 완료는 입고 창고가 담당 창고가 아니면 403이고 재고에 반영하지 않는다")
    void complete_otherWarehouse_forbidden() {
        AuthenticatedUser other = new AuthenticatedUser(6L, UserRole.WAREHOUSE_MANAGER, List.of(9L), List.of());
        when(inboundRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(inbound(InboundStatus.INSPECTING)));

        assertError(() -> inboundCompleteService.completeInbound(7L, other), ErrorCode.FORBIDDEN.name());
        verifyNoInteractions(inboundStockPort);
    }
}
