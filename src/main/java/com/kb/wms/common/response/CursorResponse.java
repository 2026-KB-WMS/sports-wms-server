package com.kb.wms.common.response;

import java.util.List;
import java.util.function.Function;

import com.kb.wms.common.paging.CursorResult;

/** 커서 페이징 목록 응답 (ADR-032 개정, #407). 전체 건수와 페이지 번호는 없다. */
public record CursorResponse<T>(
        List<T> items,
        CursorInfo cursorInfo
) {

    public static <T> CursorResponse<T> of(CursorResult<T> result) {
        return new CursorResponse<>(result.items(), CursorInfo.of(result));
    }

    /** 결과 항목을 응답 DTO로 바꿔 담는다. */
    public static <S, T> CursorResponse<T> of(CursorResult<S> result, Function<? super S, ? extends T> mapper) {
        return of(result.map(mapper));
    }

    /**
     * @param size       요청한 페이지 크기
     * @param sort       적용된 정렬 기준, {@code 필드,asc|desc} 형식 (요청에 sort가 없으면 기본 정렬)
     * @param hasNext    다음 페이지가 있는지
     * @param hasPrev    이전 페이지가 있는지
     * @param nextCursor 다음 페이지를 읽을 때 {@code cursor}로 보낼 값. 없으면 null
     * @param prevCursor 이전 페이지를 읽을 때 {@code cursor}로 보낼 값. 없으면 null
     */
    public record CursorInfo(int size, String sort, boolean hasNext, boolean hasPrev, String nextCursor,
                             String prevCursor) {

        static CursorInfo of(CursorResult<?> result) {
            return new CursorInfo(result.size(), result.sort(), result.hasNext(), result.hasPrev(),
                    result.nextCursor(), result.prevCursor());
        }
    }
}
