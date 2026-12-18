package com.B0cka.hints.model;

public record GeneratedHint(
        int level,
        String body,
        HintStatus status,
        String criticNote,
        String criticModel
) {
}
