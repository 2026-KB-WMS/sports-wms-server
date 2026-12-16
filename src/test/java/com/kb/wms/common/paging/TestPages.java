package com.kb.wms.common.paging;

import java.util.List;
import java.util.function.Function;

/**
 * 페이지네이션을 적용한 목록 테스트에서 쓰는 페이지 조건·결과 도우미.
 */
public final class TestPages {

    private TestPages() {
    }

    /** 첫 페이지, 넉넉한 크기(100), 주어진 정렬. 정렬은 쿼리 경로 기준이며 마지막은 ID 보조 정렬이다. */
    public static PageCondition firstPage(SortOrder... orders) {
        return new PageCondition(1, 100, List.of(orders));
    }

    public static SortOrder order(String property, SortDirection direction) {
        return new SortOrder(property, property, direction);
    }

    /** 커서 첫 페이지, 넉넉한 크기(100), 주어진 정렬. 정렬은 쿼리 경로 기준이며 마지막은 ID 보조 정렬이다. */
    public static CursorCondition firstCursor(SortOrder... orders) {
        return firstCursor(100, orders);
    }

    public static CursorCondition firstCursor(int size, SortOrder... orders) {
        return new CursorCondition(size, List.of(orders), null, false);
    }

    /** 응답으로 받은 커서로 같은 정렬·크기의 다음(또는 이전) 페이지 조건을 만든다. */
    public static CursorCondition fromCursor(CursorCondition base, String cursor) {
        CursorCodec.Decoded decoded = CursorCodec.decode(cursor, base.sortLabel(), base.orders().size());
        return new CursorCondition(base.size(), base.orders(), decoded.values(), decoded.backward());
    }

    /**
     * 허용된 정렬 필드 × 방향마다, 2건씩 다음 커서로 끝까지 넘긴 순서와 이전 커서로 처음까지 돌아온 순서가
     * 한 번에 읽은 순서와 같은지 본다. 커서 조건 쿼리(정렬 경로의 비교식)가 정렬마다 맞는지 실제 데이터로 확인한다.
     *
     * @param minRows 데이터가 이만큼은 있어야 의미가 있다(2건씩 넘기므로 3 이상 권장)
     */
    public static <T> void assertCursorWalk(SortSpec spec, int minRows, Function<CursorCondition, CursorResult<T>> query,
                                            Function<T, Object> idOf) {
        List<String> labels = new java.util.ArrayList<>();
        for (String field : spec.fieldNames()) {
            labels.add(field + ",asc");
            labels.add(field + ",desc");
        }
        labels.add(null);
        for (String label : labels) {
            List<Object> whole = query.apply(CursorCondition.of(100, label, null, spec)).items().stream().map(idOf).toList();
            org.assertj.core.api.Assertions.assertThat(whole).as("%s 전체", label).hasSizeGreaterThanOrEqualTo(minRows);

            List<Object> forward = new java.util.ArrayList<>();
            List<CursorResult<T>> pages = new java.util.ArrayList<>();
            CursorResult<T> page = query.apply(CursorCondition.of(2, label, null, spec));
            pages.add(page);
            page.items().forEach(i -> forward.add(idOf.apply(i)));
            while (page.hasNext()) {
                page = query.apply(CursorCondition.of(2, label, page.nextCursor(), spec));
                pages.add(page);
                page.items().forEach(i -> forward.add(idOf.apply(i)));
            }
            org.assertj.core.api.Assertions.assertThat(forward).as("%s 다음으로 넘긴 순서", label).isEqualTo(whole);
            org.assertj.core.api.Assertions.assertThat(pages.getFirst().hasPrev()).as("%s 첫 페이지 이전", label).isFalse();

            List<Object> backward = new java.util.ArrayList<>(page.items().stream().map(idOf).toList());
            while (page.hasPrev()) {
                page = query.apply(CursorCondition.of(2, label, page.prevCursor(), spec));
                backward.addAll(0, page.items().stream().map(idOf).toList());
            }
            org.assertj.core.api.Assertions.assertThat(backward).as("%s 이전으로 돌아온 순서", label).isEqualTo(whole);
        }
    }

    /** 컨트롤러·서비스 테스트에서 목 유스케이스가 돌려줄 커서 결과 (한 페이지에 전부 담김) */
    public static <T> CursorResult<T> cursorResultOf(List<T> items) {
        return new CursorResult<>(items, 20, "expiryDate,asc", null, null);
    }

    /** 컨트롤러·서비스 테스트에서 목 유스케이스가 돌려줄 결과 (한 페이지에 전부 담김) */
    public static <T> PageResult<T> resultOf(List<T> items) {
        return new PageResult<>(items, 1, 20, items.size(), "createdAt,desc");
    }
}
