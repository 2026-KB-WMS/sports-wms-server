package com.kb.wms.common.config;

import java.time.Duration;

import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import com.github.benmanes.caffeine.cache.Caffeine;

/**
 * 앱 메모리 캐시(ADR-045). 지금은 본사 대시보드만 쓴다.
 *
 * <p>캐시를 트랜잭션보다 먼저 확인하도록 순서를 앞에 둔다. 뒤에 두면 캐시에 있는 결과를 줄 때도 DB 커넥션을 잡아,
 * 커넥션 풀이 찬 동안 기다리게 된다.
 */
@Configuration
@EnableCaching(order = Ordered.LOWEST_PRECEDENCE - 1)
public class CacheConfig {

    public static final String HQ_DASHBOARD_SUMMARY = "hqDashboardSummary";
    public static final String HQ_DASHBOARD_TRENDS = "hqDashboardTrends";

    /** 본사 대시보드가 최신 값보다 늦어도 되는 최대 시간. */
    static final Duration HQ_DASHBOARD_TTL = Duration.ofSeconds(30);

    /** 조회 조건 조합이 계속 바뀌어도 메모리가 늘지 않게 막는 상한. */
    private static final long MAX_ENTRIES = 200;

    @Bean
    public CacheManager cacheManager() {
        CaffeineCacheManager manager = new CaffeineCacheManager(HQ_DASHBOARD_SUMMARY, HQ_DASHBOARD_TRENDS);
        manager.setCaffeine(Caffeine.newBuilder().expireAfterWrite(HQ_DASHBOARD_TTL).maximumSize(MAX_ENTRIES));
        return manager;
    }
}
