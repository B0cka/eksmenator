package com.B0cka.hints.pipeline;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public final class FormatGuard {

    private static final Pattern CARET = Pattern.compile("\\^");
    private static final Pattern LATEX_COMMAND = Pattern.compile("\\\\[A-Za-z]+");
    private static final Pattern DOLLAR = Pattern.compile("\\$");

    private FormatGuard() {
    }

    public static List<String> violations(String hintText) {
        List<String> problems = new ArrayList<>();
        if (hintText == null) {
            return problems;
        }
        if (CARET.matcher(hintText).find()) {
            problems.add("степень через ^ вместо надстрочных символов");
        }
        if (LATEX_COMMAND.matcher(hintText).find()) {
            problems.add("LaTeX-команда");
        }
        if (DOLLAR.matcher(hintText).find()) {
            problems.add("символ $ (LaTeX)");
        }
        return problems;
    }
}
