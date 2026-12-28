package com.kb.wms.inbound.application.service;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.kb.wms.common.documentno.DocumentNoIssuer;
import com.kb.wms.common.documentno.DocumentNoType;
import com.kb.wms.common.exception.BusinessException;
import com.kb.wms.common.exception.ErrorCode;
import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.CursorResult;
import com.kb.wms.common.paging.PeriodRequirement;
import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.inbound.application.port.in.InboundUseCase;
import com.kb.wms.inbound.application.port.in.command.InboundCancelCommand;
import com.kb.wms.inbound.application.port.in.command.InboundRegisterCommand;
import com.kb.wms.inbound.application.port.in.query.InboundSearchCondition;
import com.kb.wms.inbound.application.port.in.query.SectionCandidateCondition;
import com.kb.wms.inbound.application.port.in.result.InboundDetails;
import com.kb.wms.inbound.application.port.in.result.InboundSummary;
import com.kb.wms.inbound.application.port.in.result.InboundView;
import com.kb.wms.inbound.application.port.in.result.SectionCandidate;
import com.kb.wms.inbound.application.port.out.InboundQueryRepository;
import com.kb.wms.inbound.application.port.out.InboundRepository;
import com.kb.wms.inbound.application.port.out.PurchaseOrderRepository;
import com.kb.wms.inbound.application.port.out.SupplierOrderRepository;
import com.kb.wms.inbound.application.port.out.WarehouseAvailabilityPort;
import com.kb.wms.inbound.domain.entity.Inbound;
import com.kb.wms.inbound.domain.entity.PurchaseOrder;
import com.kb.wms.inbound.domain.entity.SupplierOrder;
import com.kb.wms.inbound.domain.enums.InboundHistoryEntityType;
import com.kb.wms.inbound.domain.enums.InboundStatus;
import com.kb.wms.inbound.exception.InboundErrorCode;
import com.kb.wms.inbound.exception.PurchaseOrderErrorCode;
import com.kb.wms.inbound.exception.SupplierOrderErrorCode;
import com.kb.wms.statushistory.application.port.in.StatusHistoryUseCase;

import lombok.RequiredArgsConstructor;

/**
 * 입고 등록·조회·취소와 검수 구역 후보 조회.
 *
 * <p>역할은 SecurityConfig가, 담당 창고 범위는 이 서비스가 검사한다(ADR-012).
 * 검수(inspect)와 완료(complete)는 각각 별도 서비스로 구현한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InboundService implements InboundUseCase {

    /** 진행 중인 상태만 볼 때는 기간 없이도 목록이 작아 기간 조건을 면제한다. */
    private static final java.util.EnumSet<InboundStatus> LIST_OPEN_STATUSES =
            java.util.EnumSet.of(InboundStatus.ARRIVED, InboundStatus.INSPECTING);

    private static final int NOTE_MAX_LENGTH = 1000;
    private static final int CANCEL_REASON_MAX_LENGTH = 500;

    private final InboundRepository inboundRepository;
    private final InboundQueryRepository inboundQueryRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final SupplierOrderRepository supplierOrderRepository;
    private final WarehouseAvailabilityPort warehouseAvailabilityPort;
    private final StatusHistoryUseCase statusHistoryUseCase;
    private final DocumentNoIssuer documentNoIssuer;

    /**
     * 진행 중인 공급처 발주서에 대해 ARRIVED 입고를 등록한다. 입고 대상 창고는 발주서가 속한 요청의 창고를 따른다.
     * 요청 행 → 발주서 행 순으로 락을 잡아, 같은 요청의 동시 취소·같은 발주서의 동시 입고 등록과 어긋나지 않게 한다.
     * 진행 중 입고는 발주서당 한 건이고, 다른 발주서의 입고는 병렬로 진행할 수 있다.
     */
    @Override
    @Transactional
    public Long registerInbound(InboundRegisterCommand command, AuthenticatedUser actor) {
        if (command.supplierOrderId() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "공급처 발주서 ID는 필수입니다.");
        }
        if (command.userId() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "처리 사용자는 필수입니다.");
        }
        LocalDateTime now = LocalDateTime.now();
        if (command.arrivedAt() != null && command.arrivedAt().isAfter(now)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "도착 일시는 현재 시각 이후일 수 없습니다.");
        }
        if (command.note() != null && command.note().length() > NOTE_MAX_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "비고는 " + NOTE_MAX_LENGTH + "자 이하여야 합니다.");
        }

        // 발주서를 통째로 읽으면 영속성 컨텍스트에 남아, 아래 FOR UPDATE가 락만 잡고 낡은 상태를 돌려준다.
        // 그래서 락 대상(발주 ID)만 읽고, 발주서는 발주 락을 잡은 뒤 처음 읽는다.
        Long purchaseOrderId = supplierOrderRepository.findPurchaseOrderIdById(command.supplierOrderId())
                .orElseThrow(() -> new BusinessException(SupplierOrderErrorCode.SUPPLIER_ORDER_NOT_FOUND));
        PurchaseOrder purchaseOrder = purchaseOrderRepository.findByIdForUpdate(purchaseOrderId)
                .orElseThrow(() -> new BusinessException(PurchaseOrderErrorCode.PURCHASE_ORDER_NOT_FOUND));
        actor.requireWarehouseAccess(purchaseOrder.getWarehouseId());
        SupplierOrder supplierOrder = supplierOrderRepository.findByIdForUpdate(command.supplierOrderId())
                .orElseThrow(() -> new BusinessException(SupplierOrderErrorCode.SUPPLIER_ORDER_NOT_FOUND));
        if (!supplierOrder.isInProgress()) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "진행 중인 공급처 발주서만 입고를 등록할 수 있습니다. 현재 상태: " + supplierOrder.getStatus());
        }
        if (inboundRepository.existsInProgressBySupplierOrderId(supplierOrder.getSupplierOrderId())) {
            throw new BusinessException(InboundErrorCode.INBOUND_IN_PROGRESS);
        }

        Inbound saved = inboundRepository.save(Inbound.register(
                documentNoIssuer.issue(DocumentNoType.INBOUND), purchaseOrder.getPurchaseOrderId(), supplierOrder.getSupplierOrderId(),
                purchaseOrder.getWarehouseId(),
                command.arrivedAt() == null ? now : command.arrivedAt(), command.note()));
        statusHistoryUseCase.record(InboundHistoryEntityType.INBOUND.name(), saved.getInboundId(),
                null, InboundStatus.ARRIVED.name(), null, command.userId());
        return saved.getInboundId();
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CursorResult<InboundSummary> getInbounds(InboundSearchCondition condition, CursorCondition cursor,
                                                    AuthenticatedUser actor) {
        List<Long> scope = actor.warehouseScope(condition.warehouseId());
        if (condition.arrivedFrom() != null && condition.arrivedTo() != null
                && condition.arrivedFrom().isAfter(condition.arrivedTo())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "도착 시작 일시는 종료 일시보다 늦을 수 없습니다.");
        }
        PeriodRequirement.check(condition.arrivedFrom(), condition.arrivedTo(), PeriodRequirement.DOCUMENT_MAX_DAYS,
                condition.purchaseOrderId() != null || condition.supplierOrderId() != null
                        || LIST_OPEN_STATUSES.contains(condition.status()),
                "arrivedFrom", "arrivedTo");
        // 담당 창고 범위 검사(403)를 통과한 뒤에만 존재 여부를 확인해, 비담당자에게 존재 여부를 흘리지 않는다.
        if (condition.warehouseId() != null) {
            warehouseAvailabilityPort.requireExists(condition.warehouseId());
        }
        if (condition.purchaseOrderId() != null
                && purchaseOrderRepository.findById(condition.purchaseOrderId()).isEmpty()) {
            throw new BusinessException(PurchaseOrderErrorCode.PURCHASE_ORDER_NOT_FOUND);
        }
        if (condition.supplierOrderId() != null
                && supplierOrderRepository.findById(condition.supplierOrderId()).isEmpty()) {
            throw new BusinessException(SupplierOrderErrorCode.SUPPLIER_ORDER_NOT_FOUND);
        }
        return inboundQueryRepository.search(new InboundSearchCondition(
                condition.status(), condition.warehouseId(), condition.purchaseOrderId(),
                condition.supplierOrderId(), condition.keyword(),
                condition.arrivedFrom(), condition.arrivedTo(), scope), cursor);
    }

    @Override
    public InboundView getInbound(Long inboundId, AuthenticatedUser actor) {
        InboundView view = inboundQueryRepository.findView(inboundId).orElseThrow(InboundService::notFound);
        actor.requireWarehouseAccess(view.warehouseId());
        if (view.status() != InboundStatus.CANCELED) {
            return view;
        }
        // 취소 사유는 CANCELED로 바뀔 때의 상태 이력에서 읽는다.
        return view.withCancelReason(statusHistoryUseCase
                .findStatusReason(InboundHistoryEntityType.INBOUND.name(), inboundId, InboundStatus.CANCELED.name())
                .orElse(null));
    }

    @Override
    public InboundDetails getInboundDetails(Long inboundId, AuthenticatedUser actor) {
        InboundView view = getInbound(inboundId, actor);
        return new InboundDetails(
                view.inboundId(), view.inboundNo(), view.status(),
                inboundQueryRepository.findLineViews(inboundId));
    }

    /**
     * 완료 전(ARRIVED·INSPECTING) 입고를 취소한다. 검수 항목은 재고에 반영되기 전이라 그대로 두고,
     * 취소 사유와 처리자는 CANCELED 전이 이력(StatusHistory)에 남긴다. 응답의 cancelReason은 이 이력에서 읽는다.
     */
    @Override
    @Transactional
    public Inbound cancelInbound(Long inboundId, InboundCancelCommand command, AuthenticatedUser actor) {
        String reason = command == null ? null : command.reason();
        if (command == null || command.userId() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "처리 사용자는 필수입니다.");
        }
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "입고를 취소할 때는 사유를 입력해야 합니다.");
        }
        if (reason.length() > CANCEL_REASON_MAX_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "취소 사유는 " + CANCEL_REASON_MAX_LENGTH + "자 이하여야 합니다.");
        }

        Inbound inbound = inboundRepository.findByIdForUpdate(inboundId).orElseThrow(InboundService::notFound);
        actor.requireWarehouseAccess(inbound.getWarehouseId());
        if (!inbound.isCancelable()) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "도착 또는 검수 중 상태의 입고만 취소할 수 있습니다. 현재 상태: " + inbound.getStatus());
        }
        InboundStatus from = inbound.getStatus();
        inbound.cancel();
        Inbound saved = inboundRepository.save(inbound);
        statusHistoryUseCase.record(InboundHistoryEntityType.INBOUND.name(), inboundId,
                from.name(), saved.getStatus().name(), reason, command.userId());
        return saved;
    }

    @Override
    public List<SectionCandidate> getAssignableSections(Long inboundId, SectionCandidateCondition condition,
                                                     AuthenticatedUser actor) {
        validateSectionCondition(condition);
        Inbound inbound = findOrThrow(inboundId);
        actor.requireWarehouseAccess(inbound.getWarehouseId());
        return inboundQueryRepository.findAssignableSections(inbound.getWarehouseId(), condition);
    }

    @Override
    public List<SectionCandidate> getDefectSections(Long inboundId, SectionCandidateCondition condition,
                                                 AuthenticatedUser actor) {
        validateSectionCondition(condition);
        Inbound inbound = findOrThrow(inboundId);
        actor.requireWarehouseAccess(inbound.getWarehouseId());
        return inboundQueryRepository.findDefectSections(inbound.getWarehouseId(), condition);
    }

    private static void validateSectionCondition(SectionCandidateCondition condition) {
        if (condition.requiredQuantity() != null && condition.requiredQuantity().signum() < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "필요 수량은 0 이상이어야 합니다.");
        }
    }

    private Inbound findOrThrow(Long inboundId) {
        return inboundRepository.findById(inboundId).orElseThrow(InboundService::notFound);
    }

    private static BusinessException notFound() {
        return new BusinessException(InboundErrorCode.INBOUND_NOT_FOUND);
    }
}
