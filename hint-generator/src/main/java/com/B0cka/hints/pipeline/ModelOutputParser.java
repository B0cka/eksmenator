package com.B0cka.hints.pipeline;

import com.B0cka.hints.ai.ModelJson;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
@RequiredArgsConstructor
public class ModelOutputParser {

    public static final Set<Integer> LEVELS = Set.of(1, 2, 3);

    private final ObjectMapper objectMapper;

    public SolveOutput parseSolve(String content) {
        SolveOutput out = read(content, SolveOutput.class);
        if (isBlank(out.solution()) || isBlank(out.answer())) {
            throw new ModelOutputException("solve: нет solution или answer");
        }
        return new SolveOutput(out.solution().trim(), out.answer().trim());
    }
    public List<HintDraft> parseHints(String content) {
        HintsOutput out = read(content, HintsOutput.class);
        if (out.hints() == null) {
            throw new ModelOutputException("split: нет массива hints");
        }

        Map<Integer, HintDraft> byLevel = new TreeMap<>();
        for (HintDraft h : out.hints()) {
            if (h == null || h.level() == null || !LEVELS.contains(h.level())) {
                throw new ModelOutputException("split: недопустимый level " + (h == null ? null : h.level()));
            }
            if (isBlank(h.text())) {
                throw new ModelOutputException("split: пустой текст подсказки уровня " + h.level());
            }
            if (byLevel.put(h.level(), new HintDraft(h.level(), h.text().trim())) != null) {
                throw new ModelOutputException("split: уровень " + h.level() + " повторяется");
            }
        }
        if (!byLevel.keySet().equals(LEVELS)) {
            throw new ModelOutputException("split: ожидались уровни 1–3, пришли " + byLevel.keySet());
        }
        return List.copyOf(byLevel.values());
    }

    public Map<Integer, Verdict> parseVerdicts(String content) {
        VerdictsOutput out = read(content, VerdictsOutput.class);
        if (out.verdicts() == null) {
            throw new ModelOutputException("critic: нет массива verdicts");
        }

        Map<Integer, Verdict> result = new HashMap<>();
        for (VerdictItem v : out.verdicts()) {
            if (v == null || v.level() == null || !LEVELS.contains(v.level()) || v.verdict() == null) {
                continue;
            }
            Optional<CriticVerdict> verdict = CriticVerdict.parse(v.verdict());
            verdict.ifPresent(cv -> result.put(v.level(), new Verdict(cv, isBlank(v.note()) ? null : v.note().trim())));
        }
        return result;
    }

    private <T> T read(String content, Class<T> type) {
        String json = ModelJson.extract(content);
        if (json == null) {
            throw new ModelOutputException("в ответе модели нет JSON");
        }
        try {
            T value = objectMapper.readValue(json, type);
            if (value == null) {
                throw new ModelOutputException("JSON пустой");
            }
            return value;
        } catch (JsonProcessingException e) {
            throw new ModelOutputException("невалидный JSON: " + e.getOriginalMessage(), e);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    public enum CriticVerdict {
        OK, SPOILER, WRONG;

        static Optional<CriticVerdict> parse(String raw) {
            try {
                return Optional.of(valueOf(raw.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }
    }

    public record Verdict(CriticVerdict verdict, String note) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SolveOutput(String solution, String answer) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record HintDraft(Integer level, String text) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record HintsOutput(List<HintDraft> hints) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record VerdictItem(Integer level, String verdict, String note) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record VerdictsOutput(List<VerdictItem> verdicts) {
    }
}
