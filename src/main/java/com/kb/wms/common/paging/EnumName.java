package com.kb.wms.common.paging;

/**
 * 커서에서 읽은 enum 정렬 값. 커서에는 enum 타입이 없어 이름만 담고,
 * 저장소는 문자열로 저장된 enum 컬럼을 문자열로 바꿔 비교한다.
 */
public record EnumName(String name) {
}
