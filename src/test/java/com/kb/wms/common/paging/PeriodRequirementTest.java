package com.kb.wms.common.paging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.kb.wms.common.exception.BusinessException;
import com.kb.wms.common.exception.ErrorCode;

class PeriodRequirementTest {

    private static final LocalDateTime FROM = LocalDateTime.of(2026, 12, 1, 0, 0);

    private static void check(LocalDateTime from, LocalDateTime to, int maxDays, boolean exempt) {
        PeriodRequirement.check(from, to, maxDays, exempt, "createdFrom", "createdTo");
    }

    private static void assertValidationError(Runnable r) {
        assertThatThrownBy(r::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
    }

    @Test
    @DisplayName("면제가 아니면 시작·종료가 모두 있어야 한다")
    void requiresBoth() {
        assertValidationError(() -> check(null, null, 7, false));
        assertValidationError(() -> check(FROM, null, 7, false));
        assertValidationError(() -> check(null, FROM, 7, false));
    }

    @Test
    @DisplayName("최대 일수 안이면 통과하고, 넘으면 거부한다. 달력 기준 7일(첫날 0시~마지막날 23:59:59)은 통과한다")
    void maxDays() {
        assertThatCode(() -> check(FROM, FROM.plusDays(6).withHour(23).withMinute(59).withSecond(59), 7, false))
                .doesNotThrowAnyException();
        assertThatCode(() -> check(FROM, FROM.plusDays(7), 7, false)).doesNotThrowAnyException();
        assertValidationError(() -> check(FROM, FROM.plusDays(7).plusSeconds(1), 7, false));
        assertValidationError(() -> check(FROM, FROM.plusDays(8), 7, false));
    }

    @Test
    @DisplayName("면제면 기간이 없어도 통과하지만, 시작이 종료보다 늦으면 거부한다")
    void exempt() {
        assertThatCode(() -> check(null, null, 7, true)).doesNotThrowAnyException();
        assertThatCode(() -> check(FROM, FROM.plusDays(30), 7, true)).doesNotThrowAnyException();
        assertValidationError(() -> check(FROM.plusDays(1), FROM, 7, true));
    }
}
