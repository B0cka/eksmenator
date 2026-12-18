package com.B0cka.hints.pipeline;

import com.B0cka.hints.model.TaskForHints;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("HintPrompts тесты")
class HintPromptsTest {

    private static final TaskForHints TASK = new TaskForHints(
            1L, "2BDA84", "math", "7", "Найдите корень уравнения 8^(9−x) = 64.", null, "7", "h".repeat(64));

    @Test
    @DisplayName("промпт нарезки: правило тона и запрет ^/LaTeX, LaTeX-пример с одним обратным слэшем")
    void splitPromptRules() {
        String prompt = new HintPrompts().split(TASK, "решение");

        assertThat(prompt)
                .contains("как хороший репетитор объясняет ученику в переписке")
                .contains("Без сленга и панибратства")
                .contains("НЕЛЬЗЯ: символ ^")
                .contains("(\\frac, \\sqrt, $…$)")
                .doesNotContain("\\\\frac")
                .contains("ПРАВИЛЬНЫЙ ОТВЕТ: 7");
    }
}
