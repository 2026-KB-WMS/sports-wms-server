package com.kb.wms.common.persistence;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.EnumName;
import com.kb.wms.common.paging.SortDirection;
import com.kb.wms.common.paging.SortOrder;

/**
 * 커서 페이징의 JPQL 조각을 만든다 (ADR-032 개정, #407).
 * 정렬 경로는 컨트롤러의 {@link com.kb.wms.common.paging.SortSpec} 화이트리스트에서만 오므로 사용자 입력이 쿼리에 들어가지 않는다.
 * 기준 값은 이름 붙은 파라미터({@code :k0}, {@code :k1} …)로 넘긴다.
 */
public final class Keyset {

    private Keyset() {
    }

    /** select 절에 붙일 정렬 경로 목록. 읽은 값으로 다음 커서를 만든다. */
    public static String selectList(CursorCondition condition) {
        return String.join(", ", condition.orders().stream().map(SortOrder::property).toList());
    }

    /** order by 절. 이전 페이지는 정렬을 뒤집어 기준 행에 가까운 쪽부터 읽는다. */
    public static String orderBy(CursorCondition condition) {
        List<String> parts = new ArrayList<>();
        for (SortOrder o : condition.orders()) {
            parts.add(o.property() + " " + (ascending(o, condition.backward()) ? "asc" : "desc"));
        }
        return " order by " + String.join(", ", parts);
    }

    /**
     * 기준 행 뒤(이전 페이지면 앞)의 행만 남기는 조건. 첫 페이지면 빈 문자열이다.
     * 정렬 (a, b, id)에 기준 값 (va, vb, vid)이면 {@code a > va or (a = va and b > vb) or (a = va and b = vb and id > vid)}이고,
     * 내림차순 경로는 부등호가 반대다. 경로 값이 null이면 비교가 안 되므로 nullable 컬럼은 정렬 경로에서 coalesce로 감싼다.
     *
     * @param params 파라미터 이름과 값을 채워 넣는다
     */
    public static String predicate(CursorCondition condition, Map<String, Object> params) {
        if (condition.first()) {
            return "";
        }
        List<SortOrder> orders = condition.orders();
        List<String> terms = new ArrayList<>();
        for (int i = 0; i < orders.size(); i++) {
            List<String> parts = new ArrayList<>();
            for (int j = 0; j < i; j++) {
                parts.add(compare(orders.get(j), j, "=", condition, params));
            }
            String op = ascending(orders.get(i), condition.backward()) ? ">" : "<";
            parts.add(compare(orders.get(i), i, op, condition, params));
            terms.add("(" + String.join(" and ", parts) + ")");
        }
        return " and (" + String.join(" or ", terms) + ")";
    }

    private static String compare(SortOrder order, int index, String op, CursorCondition condition,
                                  Map<String, Object> params) {
        Object value = condition.after().get(index);
        String name = "k" + index;
        if (value instanceof EnumName enumName) {
            // 커서에는 enum 타입이 없다. 문자열로 저장된 enum 컬럼을 문자열로 비교한다(정렬도 저장된 문자열 순서다).
            params.put(name, enumName.name());
            return "cast(" + order.property() + " as String) " + op + " :" + name;
        }
        params.put(name, value);
        return order.property() + " " + op + " :" + name;
    }

    private static boolean ascending(SortOrder order, boolean backward) {
        return (order.direction() == SortDirection.ASC) != backward;
    }
}
