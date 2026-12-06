package com.kb.wms.common.documentno;

import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 업무 번호 종류별로 마지막에 발급한 날짜와 일련번호. 날짜가 바뀌면 1부터 다시 센다. */
@Entity
@Table(name = "document_no_sequence")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DocumentNoSequence {

    @Id
    @Column(name = "sequence_key", length = 30)
    private String sequenceKey;

    @Column(name = "last_date", nullable = false)
    private LocalDate lastDate;

    @Column(name = "last_no", nullable = false)
    private long lastNo;

    DocumentNoSequence(String sequenceKey, LocalDate lastDate) {
        this.sequenceKey = sequenceKey;
        this.lastDate = lastDate;
        this.lastNo = 0;
    }

    long next(LocalDate today) {
        if (!today.equals(lastDate)) {
            this.lastDate = today;
            this.lastNo = 0;
        }
        this.lastNo++;
        return this.lastNo;
    }
}
