package com.kb.wms.outbound.adapter.out.persistence.entity;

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
 * 월×창고 배송 완료된 출고 합계(ADR-042). 조회 쿼리용 매핑이며, 쓰기는 {@code OutboundMonthlySummaryPersistenceAdapter}가 SQL로 더한다.
 */
@Entity
@Immutable
@Table(name = "outbound_monthly_summary",
        uniqueConstraints = @UniqueConstraint(name = "uk_outbound_monthly_summary_month_warehouse",
                columnNames = {"month_start", "warehouse_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OutboundMonthlySummaryJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "outbound_monthly_summary_id")
    private Long outboundMonthlySummaryId;

    /** 해당 달의 1일. */
    @Column(name = "month_start", nullable = false)
    private LocalDate monthStart;

    @Column(name = "warehouse_id", nullable = false)
    private Long warehouseId;

    @Column(name = "outbound_count", nullable = false)
    private Long outboundCount;

    /** 출고 수량(항목 shipped_quantity 합). 창고는 지점 발주의 담당 창고다. */
    @Column(name = "shipped_quantity", nullable = false)
    private Long shippedQuantity;
}
