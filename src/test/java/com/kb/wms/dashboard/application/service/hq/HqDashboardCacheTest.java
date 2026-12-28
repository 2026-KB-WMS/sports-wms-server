package com.kb.wms.dashboard.application.service.hq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import com.kb.wms.common.config.CacheConfig;
import com.kb.wms.common.exception.BusinessException;
import com.kb.wms.dashboard.application.port.in.hq.HqDashboardUseCase;
import com.kb.wms.dashboard.application.port.in.hq.query.HqTrendsQuery;
import com.kb.wms.dashboard.application.port.in.hq.result.FlowCount;
import com.kb.wms.dashboard.application.port.in.hq.result.HqDashboardTrends;
import com.kb.wms.dashboard.application.port.out.hq.HqDashboardQueryRepository;
import com.kb.wms.warehouse.application.port.in.WarehouseUseCase;

/** 본사 대시보드 캐시(ADR-045): 같은 조건은 한 번만 계산하고, 캐시에 있으면 트랜잭션도 열지 않는다. */
@SpringJUnitConfig
class HqDashboardCacheTest {

    @Configuration
    @EnableTransactionManagement
    @Import({CacheConfig.class, HqDashboardService.class})
    static class Config {

        @Bean
        HqDashboardQueryRepository repository() {
            return mock(HqDashboardQueryRepository.class);
        }

        @Bean
        WarehouseUseCase warehouseUseCase() {
            return mock(WarehouseUseCase.class);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return mock(PlatformTransactionManager.class);
        }
    }

    @Autowired HqDashboardUseCase useCase;
    @Autowired HqDashboardQueryRepository repository;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired CacheManager cacheManager;

    @BeforeEach
    void setUp() {
        cacheManager.getCacheNames().forEach(name -> cacheManager.getCache(name).clear());
        org.mockito.Mockito.reset(repository, transactionManager);
        when(repository.findInboundInProgress(any())).thenReturn(new FlowCount(0L, 0L));
        when(repository.findOutboundInProgressByWarehouse(null)).thenReturn(Map.of());
        when(repository.findMonthlyCompleted(any(), any(), any())).thenReturn(List.of());
    }

    @Test
    @DisplayName("같은 조건은 한 번만 계산하고 두 번째는 트랜잭션을 열지 않으며, 조건이 다르면 따로 계산한다")
    void cachesPerQuery() {
        HqDashboardTrends first = useCase.getTrends(new HqTrendsQuery(3, null));

        assertThat(useCase.getTrends(new HqTrendsQuery(3, null))).isSameAs(first);
        verify(repository, times(1)).findOutboundInProgressByWarehouse(null);
        verify(transactionManager, times(1)).getTransaction(any());

        useCase.getTrends(new HqTrendsQuery(3, 1L));
        verify(repository, times(1)).findOutboundInProgressByWarehouse(1L);
    }

    @Test
    @DisplayName("동시에 들어온 같은 조회는 한 번만 계산한다")
    void computesOnceUnderConcurrency() throws Exception {
        when(repository.findOutboundInProgressByWarehouse(null)).thenAnswer(invocation -> {
            Thread.sleep(200);
            return Map.of();
        });
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Future<HqDashboardTrends>> futures = IntStream.range(0, 8).mapToObj(i -> pool.submit(() -> {
                start.await();
                return useCase.getTrends(new HqTrendsQuery(6, null));
            })).toList();
            start.countDown();
            for (Future<HqDashboardTrends> future : futures) {
                future.get();
            }
        }
        verify(repository, times(1)).findOutboundInProgressByWarehouse(null);
    }

    @Test
    @DisplayName("검증 오류는 캐시를 거쳐도 그대로 던진다")
    void validationErrorPassesThrough() {
        assertThatThrownBy(() -> useCase.getTrends(new HqTrendsQuery(13, null)))
                .isExactlyInstanceOf(BusinessException.class);
    }
}
