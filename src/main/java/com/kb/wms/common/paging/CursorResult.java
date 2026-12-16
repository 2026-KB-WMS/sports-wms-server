package com.kb.wms.common.paging;

import java.util.List;
import java.util.function.Function;

/**
 * 커서 페이징 결과. 전체 건수 없이 앞뒤 페이지 커서만 준다. 커서가 null이면 그 방향에 더 읽을 행이 없다.
 *
 * @param items      이 페이지의 항목(화면에 보여 줄 순서)
 * @param size       요청한 페이지 크기
 * @param sort       적용된 첫 정렬 기준 ({@link CursorCondition#sortLabel()})
 * @param nextCursor 다음 페이지 커서
 * @param prevCursor 이전 페이지 커서
 */
public record CursorResult<T>(List<T> items, int size, String sort, String nextCursor, String prevCursor) {

    public CursorResult {
        items = List.copyOf(items);
    }

    /**
     * 저장소 어댑터가 읽은 결과로 만든다. 어댑터는 {@code size + 1}건을 읽어 남는 행이 있으면 {@code more}를 true로 주고,
     * 이전 페이지를 거꾸로 읽었다면 화면 순서로 되돌린 뒤 넘긴다.
     *
     * @param keys  항목마다 정렬 값({@code condition.orders()} 순서). {@code items}와 같은 순서·개수다
     * @param more  읽는 방향으로 이 페이지 뒤에 행이 더 있는지
     */
    public static <T> CursorResult<T> of(List<T> items, List<List<Object>> keys, boolean more, CursorCondition condition) {
        if (items.size() != keys.size()) {
            throw new IllegalArgumentException("항목과 정렬 값의 개수가 다릅니다.");
        }
        // 앞으로 읽었으면 뒤에 더 있는지는 more, 앞에는 기준 행이 있으므로 첫 페이지가 아니면 있다. 거꾸로 읽었으면 반대다.
        boolean hasNext = condition.backward() || more;
        boolean hasPrev = condition.backward() ? more : !condition.first();
        String sort = condition.sortLabel();
        String next = hasNext && !items.isEmpty() ? CursorCodec.encode(sort, false, keys.getLast()) : null;
        String prev = hasPrev && !items.isEmpty() ? CursorCodec.encode(sort, true, keys.getFirst()) : null;
        return new CursorResult<>(items, condition.size(), sort, next, prev);
    }

    public boolean hasNext() {
        return nextCursor != null;
    }

    public boolean hasPrev() {
        return prevCursor != null;
    }

    /** 항목만 다른 타입으로 바꾼다. 커서는 그대로다. */
    public <R> CursorResult<R> map(Function<? super T, ? extends R> mapper) {
        return new CursorResult<>(items.stream().<R>map(mapper).toList(), size, sort, nextCursor, prevCursor);
    }
}
