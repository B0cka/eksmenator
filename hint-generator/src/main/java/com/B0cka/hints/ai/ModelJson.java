package com.B0cka.hints.ai;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ModelJson {

    private static final Pattern FENCED = Pattern.compile("```(?:json)?\\s*([\\s\\S]*?)\\s*```", Pattern.CASE_INSENSITIVE);

    private ModelJson() {
    }

    public static String extract(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }

        Matcher m = FENCED.matcher(content);
        while (m.find()) {
            String block = m.group(1).trim();
            if (block.startsWith("{") || block.startsWith("[")) {
                return block;
            }
        }
        return firstBalanced(content);
    }

    private static String firstBalanced(String s) {
        int start = -1;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '{' || c == '[') {
                start = i;
                break;
            }
        }
        if (start < 0) {
            return null;
        }

        char open = s.charAt(start);
        char close = open == '{' ? '}' : ']';
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;

        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (escaped) {
                escaped = false;
            } else if (inString && c == '\\') {
                escaped = true;
            } else if (c == '"') {
                inString = !inString;
            } else if (!inString && c == open) {
                depth++;
            } else if (!inString && c == close && --depth == 0) {
                return s.substring(start, i + 1);
            }
        }
        return null;
    }
}
