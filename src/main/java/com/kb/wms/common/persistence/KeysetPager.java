package com.kb.wms.common.persistence;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.CursorResult;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

/**
 * 커서 페이징 두 단계 조회 (ADR-032 개정, #406).
 * 1단계는 정렬에 필요한 테이블만 조인해 기준 행 뒤의 ID와 정렬 값을 {@code size + 1}건 읽고,
 * 2단계는 그 ID로 화면 항목을 읽어 1단계 순서대로 맞춘다. 전체 건수는 세지 않는다.
 */
public final class KeysetPager {

    private KeysetPager() {
    }

    /**
     * @param idPath  ID 경로(예: {@code i.inboundId}). Long이어야 한다
     * @param fromWhere {@code from ... where ...} 조각. 정렬 경로와 필터가 쓰는 별칭을 모두 조인해 둔다
     * @param params  fromWhere의 파라미터. 커서 조건 파라미터({@code k0} …)가 더해진다
     * @param loader  ID 목록으로 항목을 읽는다(순서는 상관없다)
     * @param idOf    항목의 ID
     */
    public static <T> CursorResult<T> page(EntityManager entityManager, String idPath, String fromWhere,
                                           Map<String, Object> params, CursorCondition cursor,
                                           Function<List<Long>, List<T>> loader, Function<T, Long> idOf) {
        String jpql = "select " + idPath + ", " + Keyset.selectList(cursor) + " " + fromWhere
                + Keyset.predicate(cursor, params) + Keyset.orderBy(cursor);
        TypedQuery<Object[]> query = entityManager.createQuery(jpql, Object[].class).setMaxResults(cursor.size() + 1);
        params.forEach(query::setParameter);
        List<Object[]> rows = query.getResultList();

        boolean more = rows.size() > cursor.size();
        List<Object[]> page = new ArrayList<>(rows.subList(0, Math.min(rows.size(), cursor.size())));
        if (cursor.backward()) {
            Collections.reverse(page);
        }
        List<Long> ids = page.stream().map(r -> (Long) r[0]).toList();
        Map<Long, T> byId = ids.isEmpty() ? Map.of()
                : loader.apply(ids).stream().collect(Collectors.toMap(idOf, Function.identity()));
        List<T> items = ids.stream().map(byId::get).toList();
        List<List<Object>> keys = page.stream().map(r -> Arrays.asList(r).subList(1, r.length)).toList();
        return CursorResult.of(items, keys, more, cursor);
    }
}
