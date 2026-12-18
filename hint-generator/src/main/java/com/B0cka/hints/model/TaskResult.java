package com.B0cka.hints.model;

import java.util.List;

public record TaskResult(
        GenerationOutcome outcome,
        String modelAnswer,
        String solutionText,
        List<GeneratedHint> hints
) {

    public static TaskResult written(String modelAnswer, String solution, List<GeneratedHint> hints) {
        return new TaskResult(GenerationOutcome.HINTS_WRITTEN, modelAnswer, solution, List.copyOf(hints));
    }

    public static TaskResult mismatch(String modelAnswer, String solution) {
        return new TaskResult(GenerationOutcome.ANSWER_MISMATCH, modelAnswer, solution, List.of());
    }

    public static TaskResult error(String message) {
        return new TaskResult(GenerationOutcome.ERROR, null, message, List.of());
    }
}
