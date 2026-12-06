package com.kb.wms.common.documentno;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

/**
 * 같은 H2 DB를 쓰는 다른 통합 테스트가 번호를 이미 커밋했을 수 있으므로, 절대 번호가 아니라
 * 첫 발급 번호를 기준으로 한 상대 값을 검증한다.
 */
@SpringBootTest
@Transactional
@TestPropertySource(properties = "spring.flyway.enabled=false")
class DocumentNoIssuerTest {

    private static final String TODAY = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);

    @Autowired
    DocumentNoIssuer issuer;

    @Autowired
    DocumentNoSequenceRepository sequenceRepository;

    private static long number(String documentNo) {
        return Long.parseLong(documentNo.substring(documentNo.lastIndexOf('-') + 1));
    }

    @Test
    @DisplayName("종류별로 접두어-날짜-4자리 번호를 1씩 올려 발급하고, 종류가 다르면 번호를 따로 센다")
    void issuesSequentiallyPerType() {
        String first = issuer.issue(DocumentNoType.INBOUND);
        String second = issuer.issue(DocumentNoType.INBOUND);

        assertThat(first).matches("IB-" + TODAY + "-\\d{4}");
        assertThat(number(second)).isEqualTo(number(first) + 1);

        String outbound = issuer.issue(DocumentNoType.OUTBOUND);
        assertThat(outbound).startsWith("OB-" + TODAY + "-");
        assertThat(issuer.issue(DocumentNoType.INBOUND)).isEqualTo("IB-" + TODAY + "-"
                + String.format("%04d", number(first) + 2));
    }

    @Test
    @DisplayName("접두어가 같은 지점 발주와 공급처 발주서도 번호를 따로 센다")
    void samePrefixTypesAreCountedSeparately() {
        String storeOrder = issuer.issue(DocumentNoType.STORE_ORDER);
        issuer.issue(DocumentNoType.STORE_ORDER);

        String supplierOrder = issuer.issue(DocumentNoType.SUPPLIER_ORDER);
        String nextSupplierOrder = issuer.issue(DocumentNoType.SUPPLIER_ORDER);

        assertThat(storeOrder).startsWith("SO-" + TODAY + "-");
        assertThat(supplierOrder).startsWith("SO-" + TODAY + "-");
        assertThat(number(nextSupplierOrder)).isEqualTo(number(supplierOrder) + 1);
    }

    @Test
    @DisplayName("날짜가 바뀌면 일련번호를 1부터 다시 센다")
    void resetsWhenDateChanges() {
        issuer.issue(DocumentNoType.PURCHASE_ORDER);
        DocumentNoSequence sequence = sequenceRepository.findById(DocumentNoType.PURCHASE_ORDER.name()).orElseThrow();
        sequence.next(LocalDate.now().minusDays(1));
        sequenceRepository.saveAndFlush(sequence);

        assertThat(issuer.issue(DocumentNoType.PURCHASE_ORDER)).isEqualTo("PO-" + TODAY + "-0001");
        assertThat(issuer.issue(DocumentNoType.PURCHASE_ORDER)).isEqualTo("PO-" + TODAY + "-0002");
    }
}
