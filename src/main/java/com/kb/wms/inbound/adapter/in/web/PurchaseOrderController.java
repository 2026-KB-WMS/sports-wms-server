package com.kb.wms.inbound.adapter.in.web;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.SortDirection;
import com.kb.wms.common.paging.SortSpec;
import com.kb.wms.common.response.ApiResponse;
import com.kb.wms.common.response.CursorResponse;
import com.kb.wms.inbound.adapter.in.web.dto.request.PurchaseOrderCancelRequest;
import com.kb.wms.inbound.adapter.in.web.dto.request.PurchaseOrderConfirmRequest;
import com.kb.wms.inbound.adapter.in.web.dto.request.PurchaseOrderRegisterRequest;
import com.kb.wms.inbound.adapter.in.web.dto.request.PurchaseOrderRejectRequest;
import com.kb.wms.inbound.adapter.in.web.dto.response.PurchaseOrderConfirmResponse;
import com.kb.wms.inbound.adapter.in.web.dto.response.PurchaseOrderDetailsResponse;
import com.kb.wms.inbound.adapter.in.web.dto.response.PurchaseOrderRegisterResponse;
import com.kb.wms.inbound.adapter.in.web.dto.response.PurchaseOrderRejectResponse;
import com.kb.wms.inbound.adapter.in.web.dto.response.PurchaseOrderResponse;
import com.kb.wms.inbound.adapter.in.web.dto.response.PurchaseOrderStatusResponse;
import com.kb.wms.inbound.adapter.in.web.dto.response.PurchaseOrderSummaryResponse;
import com.kb.wms.inbound.application.port.in.PurchaseOrderUseCase;
import com.kb.wms.inbound.application.port.in.query.PurchaseOrderSearchCondition;
import com.kb.wms.inbound.application.port.in.result.PurchaseOrderLineView;
import com.kb.wms.inbound.application.port.in.result.PurchaseOrderView;
import com.kb.wms.inbound.domain.entity.PurchaseOrder;
import com.kb.wms.inbound.domain.enums.PurchaseOrderStatus;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * 발주(요청) 등록/조회/확정/반려/취소.
 * POST, GET /api/v1/purchase-orders, GET .../{id}, GET .../{id}/details,
 * PATCH .../{id}/confirm, PATCH .../{id}/reject, PATCH .../{id}/cancel
 *
 * <p>처리 사용자는 토큰 주체이고, 역할은 SecurityConfig가, 담당 창고 범위와 취소 권한(작성자·상태별)은 서비스가 검사한다.
 * 목록은 페이지네이션·정렬(page, size, sort)을 지원한다.
 */
@Tag(name = "창고 발주")
@RestController
@RequestMapping("/api/v1/purchase-orders")
@RequiredArgsConstructor
public class PurchaseOrderController {

    /** 목록 정렬 규칙. 기본은 등록 일시 최신순. */
    /** 저장소 테스트가 정렬 필드마다 커서를 확인하려고 공개한다. 항목 수·합계는 상관 하위 쿼리다(#423). */
    public static final SortSpec LIST_SORT = SortSpec.builder()
            .field("createdAt", "po.createdAt")
            .field("expectedAt", "coalesce(po.expectedAt, {ts '1970-01-01 00:00:00'})")
            .field("status", "po.status")
            .field("purchaseOrderNo", "po.purchaseOrderNo")
            .field("warehouseName", "w.name")
            .field("lineCount", "(select count(l) from PurchaseOrderLineJpaEntity l where l.purchaseOrderId = po.purchaseOrderId)")
            .field("totalAmount", "(select sum(l.lineAmount) from PurchaseOrderLineJpaEntity l where l.purchaseOrderId = po.purchaseOrderId)")
            .defaultOrder("createdAt", SortDirection.DESC)
            .tieBreaker("po.purchaseOrderId")
            .build();

    private final PurchaseOrderUseCase purchaseOrderUseCase;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PurchaseOrderRegisterResponse> registerPurchaseOrder(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @Valid @RequestBody PurchaseOrderRegisterRequest request) {
        Long purchaseOrderId = purchaseOrderUseCase.registerPurchaseOrder(request.toCommand(principal.userId()), principal);
        PurchaseOrderView view = purchaseOrderUseCase.getPurchaseOrder(purchaseOrderId, principal);
        List<PurchaseOrderLineView> lines =
                purchaseOrderUseCase.getPurchaseOrderDetails(purchaseOrderId, principal).items();
        return ApiResponse.created(PurchaseOrderRegisterResponse.of(view, lines));
    }

    @GetMapping
    public ApiResponse<CursorResponse<PurchaseOrderSummaryResponse>> getPurchaseOrders(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam(required = false) PurchaseOrderStatus status,
            @RequestParam(required = false) Long warehouseId,
            @RequestParam(required = false) Long supplierId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime createdTo,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String cursor) {
        CursorCondition cursorCondition = CursorCondition.of(size, sort, cursor, LIST_SORT);
        return ApiResponse.ok(CursorResponse.of(
                purchaseOrderUseCase.getPurchaseOrders(PurchaseOrderSearchCondition.unscoped(
                        status, warehouseId, supplierId, keyword, createdFrom, createdTo), cursorCondition, principal),
                PurchaseOrderSummaryResponse::from));
    }

    @GetMapping("/{purchaseOrderId}")
    public ApiResponse<PurchaseOrderResponse> getPurchaseOrder(@AuthenticationPrincipal AuthenticatedUser principal,
                                                            @PathVariable Long purchaseOrderId) {
        return ApiResponse.ok(PurchaseOrderResponse.from(
                purchaseOrderUseCase.getPurchaseOrder(purchaseOrderId, principal)));
    }

    @GetMapping("/{purchaseOrderId}/details")
    public ApiResponse<PurchaseOrderDetailsResponse> getPurchaseOrderDetails(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable Long purchaseOrderId) {
        return ApiResponse.ok(PurchaseOrderDetailsResponse.from(
                purchaseOrderUseCase.getPurchaseOrderDetails(purchaseOrderId, principal)));
    }

    @PatchMapping("/{purchaseOrderId}/confirm")
    public ApiResponse<PurchaseOrderConfirmResponse> confirmPurchaseOrder(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable Long purchaseOrderId,
            @Valid @RequestBody(required = false) PurchaseOrderConfirmRequest request) {
        PurchaseOrderConfirmRequest body = request != null ? request : new PurchaseOrderConfirmRequest(null);
        return ApiResponse.ok(PurchaseOrderConfirmResponse.from(
                purchaseOrderUseCase.confirmPurchaseOrder(purchaseOrderId, body.toCommand(principal.userId()))));
    }

    @PatchMapping("/{purchaseOrderId}/reject")
    public ApiResponse<PurchaseOrderRejectResponse> rejectPurchaseOrder(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable Long purchaseOrderId,
            @Valid @RequestBody PurchaseOrderRejectRequest request) {
        PurchaseOrder rejected = purchaseOrderUseCase.rejectPurchaseOrder(
                purchaseOrderId, request.toCommand(principal.userId()), principal);
        return ApiResponse.ok(PurchaseOrderRejectResponse.of(rejected, request.reason()));
    }

    @PatchMapping("/{purchaseOrderId}/cancel")
    public ApiResponse<PurchaseOrderStatusResponse> cancelPurchaseOrder(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable Long purchaseOrderId,
            @Valid @RequestBody(required = false) PurchaseOrderCancelRequest request) {
        PurchaseOrderCancelRequest body = request != null ? request : new PurchaseOrderCancelRequest(null);
        PurchaseOrder canceled = purchaseOrderUseCase.cancelPurchaseOrder(
                purchaseOrderId, body.toCommand(principal.userId()), principal);
        String cancelReason = purchaseOrderUseCase.getPurchaseOrder(purchaseOrderId, principal).cancelReason();
        return ApiResponse.ok(PurchaseOrderStatusResponse.of(canceled, cancelReason));
    }
}
