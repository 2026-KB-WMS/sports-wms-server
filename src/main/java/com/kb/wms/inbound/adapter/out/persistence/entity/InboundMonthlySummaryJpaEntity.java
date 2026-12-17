package com.kb.wms.inbound.adapter.out.persistence.entity;

import java.time.LocalDate;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 월×창고 완료된 입고 합계(ADR-042). 조회 쿼리용 매핑이며, 쓰기는 {@code InboundMonthlySummaryPersistenceAdapter}가 SQL로 더한다.
 */
@Entity
@Immutable
@Table(name = "inbound_monthly_summary",
        uniqueConstraints = @UniqueConstraint(name = "uk_inbound_monthly_summary_month_warehouse",
                columnNames = {"month_start", "warehouse_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InboundMonthlySummaryJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "inbound_monthly_summary_id")
    private Long inboundMonthlySummaryId;

    /** 해당 달의 1일. */
    @Column(name = "month_start", nullable = false)
    private LocalDate monthStart;

    @Column(name = "warehouse_id", nullable = false)
    private Long warehouseId;

    @Column(name = "inbound_count", nullable = false)
    private Long inboundCount;

    /** 합격·불량을 합친 입고 수량(항목 received_quantity 합). */
    @Column(name = "received_quantity", nullable = false)
    private Long receivedQuantity;
}
