package com.kb.wms.common.paging;

import java.util.List;

/**
 * 커서 페이징 조건 (ADR-032 개정, #407). 전체 건수 없이 기준 행의 앞이나 뒤로 {@code size}건을 읽는다.
 *
 * @param size     페이지 크기
 * @param orders   적용할 정렬. 마지막은 항상 ID 보조 정렬이다
 * @param after    기준 행의 정렬 값({@code orders}와 같은 순서). 첫 페이지면 null
 * @param backward true면 기준 행의 앞(이전 페이지)을 읽는다
 */
public record CursorCondition(int size, List<SortOrder> orders, List<Object> after, boolean backward) {

    public CursorCondition {
        orders = List.copyOf(orders);
        after = after == null ? null : List.copyOf(after);
    }

    /**
     * 요청 파라미터를 읽어 검증한다. {@code size}·{@code sort} 규칙은 {@link PageCondition#of}와 같다.
     *
     * @throws com.kb.wms.common.exception.BusinessException size·sort가 잘못됐거나, cursor를 읽을 수 없거나
     *                                                       다른 sort로 만든 cursor면 400 VALIDATION_ERROR
     */
    public static CursorCondition of(Integer size, String sort, String cursor, SortSpec spec) {
        int resolvedSize = size == null ? PageCondition.DEFAULT_SIZE : size;
        if (resolvedSize < 1 || resolvedSize > PageCondition.MAX_SIZE) {
            throw PageCondition.validation("size는 1 이상 " + PageCondition.MAX_SIZE + " 이하여야 합니다.");
        }
        List<SortOrder> orders = spec.withTieBreaker(PageCondition.resolveOrders(sort, spec));
        if (cursor == null || cursor.isBlank()) {
            return new CursorCondition(resolvedSize, orders, null, false);
        }
        CursorCodec.Decoded decoded = CursorCodec.decode(cursor, sortLabel(orders), orders.size());
        return new CursorCondition(resolvedSize, orders, decoded.values(), decoded.backward());
    }

    public boolean first() {
        return after == null;
    }

    /** 응답 {@code cursorInfo.sort}에 내려줄 값. 사용자에게 보이는 첫 정렬 기준이다 (예: {@code expiryDate,asc}). */
    public String sortLabel() {
        return sortLabel(orders);
    }

    private static String sortLabel(List<SortOrder> orders) {
        SortOrder first = orders.get(0);
        return first.field() + "," + first.direction().lowerName();
    }
}
