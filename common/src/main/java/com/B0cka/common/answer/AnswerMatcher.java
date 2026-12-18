package com.B0cka.common.answer;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Сверка ответа с эталоном из ege_tasks.answer.
 * <p>
 * math: если обе стороны — числа, сравниваем по значению (запятая = точка, 0,90 = 0.9).
 * Иначе и для остальных предметов — без учёта регистра и пробелов, строгое равенство.
 */
public final class AnswerMatcher {

    private static final String MATH = "math";

    // Только обычная десятичная запись: без экспоненты, дробей, NaN/Infinity
    private static final Pattern PLAIN_DECIMAL = Pattern.compile("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)");

    // \s не ловит неразрывные пробелы, которые приходят при копипасте
    private static final Pattern NUMBER_SPACES = Pattern.compile("[\\s\\u00A0\\u2007\\u202F]+");

    private AnswerMatcher() {
    }

    public static boolean matches(String subject, String expected, String actual) {
        if (expected == null || expected.isBlank() || actual == null) {
            return false;
        }

        if (MATH.equals(subject)) {
            BigDecimal expectedNumber = parseNumber(expected);
            BigDecimal actualNumber = parseNumber(actual);
            if (expectedNumber != null && actualNumber != null) {
                return expectedNumber.compareTo(actualNumber) == 0;
            }
        }

        return normalize(expected).equals(normalize(actual));
    }

    private static BigDecimal parseNumber(String value) {
        String cleaned = NUMBER_SPACES.matcher(value).replaceAll("")
                .replace(',', '.')
                .replace('−', '-'); // типографский минус из текстов ФИПИ

        if (!PLAIN_DECIMAL.matcher(cleaned).matches()) {
            return null;
        }
        return new BigDecimal(cleaned);
    }

    private static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }
}
