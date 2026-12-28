package com.kb.wms.inventory.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.common.security.UserRole;
import com.kb.wms.inventory.application.port.in.InventoryQueryUseCase;
import com.kb.wms.inventory.application.port.in.query.LowStockSearchCondition;
import com.kb.wms.inventory.application.port.out.InventoryQueryRepository;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:inventory_isolation;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.flyway.enabled=false"
})
class InventoryQueryIsolationTest {

    @Autowired private InventoryQueryUseCase queries;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private InventoryQueryRepository repository;

    // 테스트 트랜잭션으로 감싸지 않고 서비스가 직접 시작한 트랜잭션의 연결을 검사한다.
    @Test
    void lowStockUsesRepeatableReadAndSimpleLookupKeepsReadCommitted() {
        when(repository.existsWarehouse(1L)).thenAnswer(call -> {
            assertIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            return true;
        });
        when(repository.existsStockInSection(2L)).thenAnswer(call -> {
            assertIsolation(Connection.TRANSACTION_READ_COMMITTED);
            return true;
        });

        var actor = new AuthenticatedUser(1L, UserRole.HQ_ADMIN, List.of(), List.of());
        queries.getLowStock(LowStockSearchCondition.unscoped(1L, null), null, actor);
        assertThat(queries.hasStockInSection(2L)).isTrue();
    }

    private void assertIsolation(int expected) {
        assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
        Integer isolation = jdbc.execute((ConnectionCallback<Integer>) Connection::getTransactionIsolation);
        assertThat(isolation).isEqualTo(expected);
    }
}
