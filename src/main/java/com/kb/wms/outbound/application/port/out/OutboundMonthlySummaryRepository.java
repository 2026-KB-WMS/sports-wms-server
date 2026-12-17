package com.kb.wms.outbound.application.port.out;

import java.time.YearMonth;

/**
 * 월×창고 배송 완료된 출고 합계(ADR-042). 대시보드가 월별 완료 건수·수량을 원본 전체 집계 없이 읽도록 배송 완료 트랜잭션에서 더한다.
 */
public interface OutboundMonthlySummaryRepository {

    /** 배송 완료 시각(delivered_at)이 속한 달의 합계에 한 건과 수량을 더한다. 행이 없으면 만든다. */
    void addCompleted(YearMonth month, Long warehouseId, long quantity);
}
