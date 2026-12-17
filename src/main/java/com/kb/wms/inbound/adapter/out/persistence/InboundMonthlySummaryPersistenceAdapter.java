package com.kb.wms.inbound.adapter.out.persistence;

import java.sql.Date;
import java.time.YearMonth;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.kb.wms.inbound.application.port.out.InboundMonthlySummaryRepository;

import lombok.RequiredArgsConstructor;

/**
 * 월×창고 완료된 입고 합계를 차이만큼 더한다(ADR-042). 같은 달·창고의 입고 완료는 이 행에서 순서대로 처리되므로
 * 서비스는 이 호출을 트랜잭션의 마지막 쓰기로 둬 잠금을 짧게 쥔다.
 */
@Component
@RequiredArgsConstructor
public class InboundMonthlySummaryPersistenceAdapter implements InboundMonthlySummaryRepository {

    private static final String UPDATE = """
            update inbound_monthly_summary
            set inbound_count = inbound_count + 1, received_quantity = received_quantity + ?
            where month_start = ? and warehouse_id = ?""";

    private static final String INSERT = """
            insert into inbound_monthly_summary (month_start, warehouse_id, inbound_count, received_quantity)
            values (?, ?, 1, ?)""";

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void addCompleted(YearMonth month, Long warehouseId, long quantity) {
        Date monthStart = Date.valueOf(month.atDay(1));
        if (jdbcTemplate.update(UPDATE, quantity, monthStart, warehouseId) > 0) {
            return;
        }
        try {
            jdbcTemplate.update(INSERT, monthStart, warehouseId, quantity);
        } catch (DuplicateKeyException e) {
            // 같은 달·창고의 첫 입고 완료가 다른 트랜잭션에서 동시에 일어나 그쪽이 먼저 행을 만들었다.
            jdbcTemplate.update(UPDATE, quantity, monthStart, warehouseId);
        }
    }
}
