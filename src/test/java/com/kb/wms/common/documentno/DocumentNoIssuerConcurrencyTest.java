package com.kb.wms.common.documentno;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 같은 순간에 번호를 받는 트랜잭션이 여럿이어도 번호가 겹치거나 빠지지 않는다(#370).
 * 개수 + 1 방식에서는 여럿이 같은 번호를 읽어 한쪽이 유니크 제약으로 실패했다.
 * H2에서는 InnoDB의 락 동작까지 보이지 않으므로 MySQL 확인은 scripts/perf/s4_concurrency.py로 한다.
 */
@SpringBootTest
@TestPropertySource(properties = "spring.flyway.enabled=false")
class DocumentNoIssuerConcurrencyTest {

    private static final int THREADS = 20;

    @Autowired
    DocumentNoIssuer issuer;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Test
    @DisplayName("같은 종류의 번호를 동시에 받아도 번호가 모두 다르고 연속이다")
    void concurrentIssueDoesNotDuplicate() throws Exception {
        // 번호표 행이 없을 때의 첫 생성 경쟁은 운영에서는 마이그레이션이 행을 미리 넣어 없앤다.
        transactionTemplate.executeWithoutResult(status -> issuer.issue(DocumentNoType.OUTBOUND));

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < THREADS; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return transactionTemplate.execute(status -> issuer.issue(DocumentNoType.OUTBOUND));
                }));
            }
            ready.await(10, TimeUnit.SECONDS);
            start.countDown();

            List<Long> numbers = new ArrayList<>();
            for (Future<String> future : futures) {
                String documentNo = future.get(30, TimeUnit.SECONDS);
                numbers.add(Long.parseLong(documentNo.substring(documentNo.lastIndexOf('-') + 1)));
            }

            assertThat(numbers).doesNotHaveDuplicates();
            long min = numbers.stream().mapToLong(Long::longValue).min().orElseThrow();
            long max = numbers.stream().mapToLong(Long::longValue).max().orElseThrow();
            assertThat(max - min).isEqualTo(THREADS - 1);
        } finally {
            pool.shutdownNow();
        }
    }
}
