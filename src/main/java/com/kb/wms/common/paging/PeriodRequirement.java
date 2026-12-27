package com.kb.wms.common.paging;

import java.time.LocalDateTime;

import com.kb.wms.common.exception.BusinessException;
import com.kb.wms.common.exception.ErrorCode;

/**
 * 시간이 있는 기록 목록(입고·출고·할당·발주·재고 이력)의 기간 조건 검사 (ADR-032).
 * 기간을 좁혀야 읽는 행이 기간 컬럼의 인덱스 범위로 제한된다.
 */
public final class PeriodRequirement {

    /** 업무 문서 목록의 최대 조회 기간(일) */
    public static final int DOCUMENT_MAX_DAYS = 92;

    /** 재고 이력 목록의 최대 조회 기간(일). 화면의 최근 30일 조회에 맞춘 값이다(#399). */
    public static final int TRANSACTION_MAX_DAYS = 30;

    private PeriodRequirement() {
    }

    /**
     * 면제가 아니면 시작·종료 일시가 모두 있어야 하고 {@code maxDays}를 넘으면 안 된다.
     * 면제는 특정 문서·상품을 ID로 좁혔거나 진행 중 상태만 보는 경우로, 서비스가 정한다.
     * 시작이 종료보다 늦은 경우는 면제와 무관하게 거부한다.
     *
     * @param fromName 오류 메시지에 쓸 시작 파라미터 이름 (예: {@code createdFrom})
     * @param toName   오류 메시지에 쓸 종료 파라미터 이름
     */
    public static void check(LocalDateTime from, LocalDateTime to, int maxDays, boolean exempt,
                             String fromName, String toName) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, fromName + "는 " + toName + "보다 늦을 수 없습니다.");
        }
        if (exempt) {
            return;
        }
        if (from == null || to == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    fromName + "와 " + toName + "는 필수입니다. 최대 " + maxDays + "일까지 조회할 수 있습니다.");
        }
        if (to.isAfter(from.plusDays(maxDays))) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "조회 기간은 최대 " + maxDays + "일까지 지정할 수 있습니다.");
        }
    }
}
