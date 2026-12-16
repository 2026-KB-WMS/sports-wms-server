package com.kb.wms.common.paging;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * 커서 문자열을 만들고 읽는다. 커서에는 기준 행의 정렬 값(ID 보조 정렬 포함), 정렬 기준, 방향이 들어간다.
 * 화면은 내용을 알 필요 없이 받은 값을 그대로 돌려보낸다.
 *
 * <p>형식: 토큰을 각각 Base64URL로 인코딩해 {@code .}으로 잇는다.
 * 토큰은 {@code v1}, 정렬 기준({@code expiryDate,asc}), 방향({@code N}=다음, {@code P}=이전), 값들 순서다.
 * 값은 타입 한 글자 + {@code :} + 문자열이다(S 문자열, L Long, I Integer, N BigDecimal, D 날짜, T 일시, E enum 이름).
 */
final class CursorCodec {

    private static final String VERSION = "v1";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private CursorCodec() {
    }

    static String encode(String sortLabel, boolean backward, List<Object> values) {
        List<String> tokens = new ArrayList<>();
        tokens.add(VERSION);
        tokens.add(sortLabel);
        tokens.add(backward ? "P" : "N");
        for (Object value : values) {
            tokens.add(encodeValue(value));
        }
        return String.join(".", tokens.stream().map(t -> ENCODER.encodeToString(t.getBytes(StandardCharsets.UTF_8))).toList());
    }

    /**
     * @param expectedSortLabel 이번 요청의 정렬 기준. 커서를 만든 정렬과 다르면 거절한다
     * @param valueCount        정렬 값 개수(ID 보조 정렬 포함)
     */
    static Decoded decode(String cursor, String expectedSortLabel, int valueCount) {
        List<String> tokens = new ArrayList<>();
        try {
            for (String part : cursor.split("\\.", -1)) {
                tokens.add(new String(DECODER.decode(part), StandardCharsets.UTF_8));
            }
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        if (tokens.size() != 3 + valueCount || !VERSION.equals(tokens.get(0))) {
            throw invalid();
        }
        if (!tokens.get(1).equals(expectedSortLabel)) {
            throw PageCondition.validation("cursor는 같은 sort로 만든 값이어야 합니다. 정렬을 바꾸면 cursor 없이 다시 조회합니다.");
        }
        boolean backward = switch (tokens.get(2)) {
            case "N" -> false;
            case "P" -> true;
            default -> throw invalid();
        };
        List<Object> values = new ArrayList<>();
        for (String token : tokens.subList(3, tokens.size())) {
            values.add(decodeValue(token));
        }
        return new Decoded(backward, values);
    }

    record Decoded(boolean backward, List<Object> values) {
    }

    private static String encodeValue(Object value) {
        return switch (value) {
            case String s -> "S:" + s;
            case Long l -> "L:" + l;
            case Integer i -> "I:" + i;
            case BigDecimal n -> "N:" + n.toPlainString();
            case LocalDate d -> "D:" + d;
            case LocalDateTime t -> "T:" + t;
            case Enum<?> e -> "E:" + e.name();
            case null -> throw new IllegalStateException("커서 정렬 값은 null일 수 없습니다. 정렬 경로에 coalesce를 씁니다.");
            default -> throw new IllegalStateException("커서에 담을 수 없는 정렬 값 타입: " + value.getClass());
        };
    }

    private static Object decodeValue(String token) {
        if (token.length() < 2 || token.charAt(1) != ':') {
            throw invalid();
        }
        String raw = token.substring(2);
        try {
            return switch (token.charAt(0)) {
                case 'S' -> raw;
                case 'L' -> Long.valueOf(raw);
                case 'I' -> Integer.valueOf(raw);
                case 'N' -> new BigDecimal(raw);
                case 'D' -> LocalDate.parse(raw);
                case 'T' -> LocalDateTime.parse(raw);
                case 'E' -> new EnumName(raw);
                default -> throw invalid();
            };
        } catch (NumberFormatException | DateTimeParseException e) {
            throw invalid();
        }
    }

    private static RuntimeException invalid() {
        return PageCondition.validation("cursor 값이 올바르지 않습니다.");
    }
}
