package com.B0cka.hints.pipeline;

import com.B0cka.common.answer.AnswerMatcher;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SpoilerGuard {

    private static final Pattern NUMBER = Pattern.compile("(?<![\\d.,])\\d+(?:[.,]\\d+)?(?![\\d.,]*\\d)");

    private SpoilerGuard() {
    }

    public static boolean containsAnswer(String subject, String answer, String hintText) {
        if (answer == null || answer.isBlank() || hintText == null) {
            return false;
        }

        BigDecimal value = parse(answer);
        if (value == null || isSingleDigitInteger(value)) {
            return false;
        }

        String unsignedAnswer = value.abs().toPlainString();
        Matcher m = NUMBER.matcher(hintText);
        while (m.find()) {
            if (AnswerMatcher.matches(subject, unsignedAnswer, m.group())) {
                return true;
            }
        }
        return false;
    }

    private static BigDecimal parse(String answer) {
        try {
            return new BigDecimal(answer.trim().replace(',', '.').replace('−', '-'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isSingleDigitInteger(BigDecimal value) {
        BigDecimal abs = value.abs().stripTrailingZeros();
        return abs.scale() <= 0 && abs.compareTo(BigDecimal.TEN) < 0;
    }
}
