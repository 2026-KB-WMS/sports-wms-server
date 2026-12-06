package com.kb.wms.common.documentno;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/**
 * 업무 번호 발급: {@code IB-20261206-0001} (접두어-날짜-일련번호 4자리).
 *
 * <p>종류별 번호표 행을 잠그고 올리므로 동시에 등록해도 번호가 겹치지 않는다(ADR-006의 락 규칙과 같은 방식).
 * 잠금은 호출자의 트랜잭션이 끝날 때 풀리니, 번호는 저장 직전에 받아 잠금 시간을 줄인다.
 * 행은 마이그레이션이 미리 넣어 둔다. 없으면 만들지만, 그때는 첫 요청끼리 충돌할 수 있다.
 */
@Component
@RequiredArgsConstructor
public class DocumentNoIssuer {

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.BASIC_ISO_DATE;

    private final DocumentNoSequenceRepository sequenceRepository;

    @Transactional(propagation = Propagation.MANDATORY)
    public String issue(DocumentNoType type) {
        DocumentNoSequence sequence = sequenceRepository.findByKeyForUpdate(type.name())
                .orElseGet(() -> sequenceRepository.saveAndFlush(new DocumentNoSequence(type.name(), LocalDate.now())));
        // 날짜는 락을 잡은 뒤에 읽는다. 먼저 읽으면 자정 무렵 늦게 락을 잡은 요청이 날짜를 되돌려 번호가 겹칠 수 있다.
        LocalDate today = LocalDate.now();
        long number = sequence.next(today);
        return String.format("%s-%s-%04d", type.getPrefix(), today.format(DATE_FORMAT), number);
    }
}
