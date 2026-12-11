package com.kb.wms.outbound.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import com.kb.wms.common.exception.BusinessException;
import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.common.security.UserRole;
import com.kb.wms.inventory.adapter.out.persistence.repository.InventoryLotJpaRepository;
import com.kb.wms.inventory.adapter.out.persistence.repository.LotJpaRepository;
import com.kb.wms.inventory.application.port.in.LotUseCase;
import com.kb.wms.inventory.application.port.in.command.LotStatusChangeCommand;
import com.kb.wms.inventory.domain.enums.LotStatus;
import com.kb.wms.outbound.application.port.in.StockAllocationUseCase;
import com.kb.wms.outbound.application.port.in.command.StockAllocateCommand;
import com.kb.wms.outbound.support.OutboundTestFixture;
import com.kb.wms.outbound.support.OutboundTestFixture.Scenario;

/**
 * 할당이 로트 상태를 락 없이 읽어, 격리와 겹치면 격리된 로트에 할당을 만드는지 본다(#379).
 *
 * <p>로트 격리는 로트 → 재고 행 순서로 잠근다. 순서를 고정하려고 테스트가 같은 순서로 로트·재고 행 락을 먼저 쥐어,
 * 할당이 FEFO 후보를 읽은 뒤 그 락 앞에서 멈추게 하고, 같은 트랜잭션에서 로트를 격리해 커밋한다.
 * 수정 전 할당은 재고 행만 잠근 뒤 로트 상태를 락 없이 읽어, MySQL에서는 FEFO 조회 때 만들어진 스냅샷(격리 전)을 봤다.
 * 테스트 메서드는 트랜잭션을 걸지 않는다.
 */
@SpringBootTest
@Import(OutboundTestFixture.class)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class AllocateLotStatusStaleReadTest {

    private static final AuthenticatedUser HQ = new AuthenticatedUser(1L, UserRole.HQ_ADMIN, List.of(), List.of());
    private static final Long USER = 9L;

    @Autowired OutboundTestFixture fixture;
    @Autowired StockAllocationUseCase allocationUseCase;
    @Autowired LotUseCase lotUseCase;
    @Autowired InventoryLotJpaRepository inventoryLotJpaRepository;
    @Autowired LotJpaRepository lotJpaRepository;
    @Autowired TransactionTemplate transactionTemplate;

    @AfterEach
    void tearDown() {
        fixture.cleanUp();
    }

    @Test
    @DisplayName("할당이 재고 행 락을 기다리는 사이 로트가 격리되면 격리된 로트에 할당하지 않는다")
    void allocate_whileLotQuarantined_isRejected() throws Exception {
        Scenario s = fixture.create(50, 10);
        Long lotId = inventoryLotJpaRepository.findById(s.inventoryLotId()).orElseThrow().getLotId();

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> allocate = transactionTemplate.execute(status -> {
                // 로트 격리와 같은 순서(로트 → 재고 행)로 락을 먼저 쥐어, 할당이 FEFO 후보를 읽은 뒤 이 락 앞에서 멈추게 한다.
                lotJpaRepository.findByIdForUpdate(lotId).orElseThrow();
                inventoryLotJpaRepository.findByIdForUpdate(s.inventoryLotId()).orElseThrow();
                Future<?> future = executor.submit(
                        () -> allocationUseCase.allocate(new StockAllocateCommand(s.orderId(), USER), HQ));
                sleep(1000);

                // 같은 트랜잭션에 참여하므로 로트·재고 행 락은 이미 쥐고 있다. 할당 0이라 격리가 허용된다.
                lotUseCase.changeLotStatus(lotId,
                        new LotStatusChangeCommand(LotStatus.QUARANTINED, "격리 경합 테스트", USER));
                return future;
            });

            String failure = null;
            try {
                allocate.get(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                failure = cause instanceof BusinessException be ? be.getErrorCodeName() : cause.getClass().getSimpleName();
            }

            LotStatus lotStatus = lotJpaRepository.findById(lotId).orElseThrow().getStatus();
            long allocated = inventoryLotJpaRepository.findById(s.inventoryLotId()).orElseThrow().getAllocatedQuantity();
            System.out.println("[LOT-STALE allocate] 할당 결과=" + (failure == null ? "성공" : failure)
                    + ", 로트 상태=" + lotStatus + ", 재고 할당 수량=" + allocated);

            assertThat(lotStatus).isEqualTo(LotStatus.QUARANTINED);
            assertThat(allocated).as("격리된 로트에 걸린 할당 수량").isZero();
            assertThat(failure).as("할당은 LOT_NOT_AVAILABLE로 거절돼야 한다").isEqualTo("LOT_NOT_AVAILABLE");
        } finally {
            executor.shutdown();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
