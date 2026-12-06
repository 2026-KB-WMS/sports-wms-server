package com.kb.wms.common.documentno;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 업무 번호 종류. 번호표 행의 키는 접두어가 아니라 이름이다(지점 발주와 공급처 발주서가 같은 {@code SO-}를 쓴다).
 */
@Getter
@RequiredArgsConstructor
public enum DocumentNoType {

    INBOUND("IB"),
    PURCHASE_ORDER("PO"),
    SUPPLIER_ORDER("SO"),
    OUTBOUND("OB"),
    STORE_ORDER("SO");

    private final String prefix;
}
