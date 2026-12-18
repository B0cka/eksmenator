package com.B0cka.hints.pipeline;

import com.B0cka.hints.ai.ChatModel;
import com.B0cka.hints.ai.ModelCallException;
import com.B0cka.hints.model.GeneratedHint;
import com.B0cka.hints.model.GenerationOutcome;
import com.B0cka.hints.model.HintStatus;
import com.B0cka.hints.model.TaskForHints;
import com.B0cka.hints.model.TaskResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("HintPipeline тесты")
class HintPipelineTest {

    private static final TaskForHints TASK = new TaskForHints(
            1L, "A33A46", "math", "1", "В треугольнике ABC ... Найдите cos A.", null, "0.9", "h".repeat(64));

    private static final String SOLVE_OK = """
            ```json
            {"solution": "AC = √(100 − 19) = 9, cos A = 9/10", "answer": "0,9"}
            ```""";

    private static final String HINTS = """
            {"hints": [
              {"level": 1, "text": "Косинус острого угла — отношение прилежащего катета к гипотенузе."},
              {"level": 2, "text": "Найди AC по теореме Пифагора: AC² = AB² − BC²."},
              {"level": 3, "text": "Получаем cos A = 0,9."}
            ]}""";

    private static final String VERDICTS = """
            {"verdicts": [
              {"level": 1, "verdict": "OK"},
              {"level": 2, "verdict": "WRONG", "note": "перепутаны катеты"},
              {"level": 3, "verdict": "OK"}
            ]}""";

    private final ModelOutputParser parser = new ModelOutputParser(new ObjectMapper());
    private final HintPrompts prompts = new HintPrompts();

    /** Отвечает по этапу, определённому по тексту промпта. */
    private static FakeAi solver(String solveAnswer, String hints) {
        return new FakeAi("solver-model", p -> p.startsWith("Ты — эксперт") ? solveAnswer : hints);
    }

    @Test
    @DisplayName("ответ совпал: 3 подсказки, статусы по критику, страховка ловит ответ в тексте")
    void happyPath() {
        FakeAi critic = new FakeAi("critic-model", p -> VERDICTS);
        HintPipeline pipeline = new HintPipeline(solver(SOLVE_OK, HINTS), critic, prompts, parser);

        TaskResult result = pipeline.process(TASK);

        assertThat(result.outcome()).isEqualTo(GenerationOutcome.HINTS_WRITTEN);
        assertThat(result.modelAnswer()).isEqualTo("0,9");
        assertThat(result.hints()).extracting(GeneratedHint::status)
                .containsExactly(HintStatus.VERIFIED, HintStatus.FLAGGED, HintStatus.FLAGGED);
        assertThat(result.hints().get(1).criticNote()).isEqualTo("WRONG: перепутаны катеты");
        // критик сказал OK, но в тексте правильный ответ — страховка важнее
        assertThat(result.hints().get(2).criticNote()).startsWith("Содержит правильный ответ 0.9");
        assertThat(result.hints()).extracting(GeneratedHint::criticModel).containsOnly("critic-model");

        assertThat(critic.prompts).singleElement().asString()
                .contains("ПРАВИЛЬНЫЙ ОТВЕТ: 0.9")
                .contains("2: Найди AC по теореме Пифагора");
    }

    @Test
    @DisplayName("каретка в тексте: критик сказал OK, но подсказка уходит в FLAGGED с причиной формата")
    void caretFlaggedDespiteCritic() {
        String caretHints = HINTS.replace("Получаем cos A = 0,9.", "Осталось вычислить √(10^2 − 19) и поделить на 10.");
        HintPipeline pipeline = new HintPipeline(solver(SOLVE_OK, caretHints),
                new FakeAi("critic-model", p -> VERDICTS.replace("WRONG", "OK")), prompts, parser);

        GeneratedHint level3 = pipeline.process(TASK).hints().get(2);

        assertThat(level3.status()).isEqualTo(HintStatus.FLAGGED);
        assertThat(level3.criticNote()).isEqualTo("Формат: степень через ^ вместо надстрочных символов");
    }

    @Test
    @DisplayName("ответ не совпал: подсказки не генерируются, критик не вызывается")
    void answerMismatch() {
        FakeAi solver = solver("{\"solution\": \"...\", \"answer\": \"0.8\"}", HINTS);
        FakeAi critic = new FakeAi("critic-model", p -> VERDICTS);

        TaskResult result = new HintPipeline(solver, critic, prompts, parser).process(TASK);

        assertThat(result.outcome()).isEqualTo(GenerationOutcome.ANSWER_MISMATCH);
        assertThat(result.modelAnswer()).isEqualTo("0.8");
        assertThat(result.hints()).isEmpty();
        assertThat(solver.prompts).hasSize(1);
        assertThat(critic.prompts).isEmpty();
    }

    @Test
    @DisplayName("критик упал: подсказки PENDING без critic_model")
    void criticFailure() {
        FakeAi critic = new FakeAi("critic-model", p -> {
            throw new ModelCallException("HTTP 503", 503, true, null);
        });
        String safeHints = HINTS.replace("Получаем cos A = 0,9.", "Осталось поделить AC на AB.");

        TaskResult result = new HintPipeline(solver(SOLVE_OK, safeHints), critic, prompts, parser).process(TASK);

        assertThat(result.outcome()).isEqualTo(GenerationOutcome.HINTS_WRITTEN);
        assertThat(result.hints()).extracting(GeneratedHint::status).containsOnly(HintStatus.PENDING);
        assertThat(result.hints()).extracting(GeneratedHint::criticModel).containsOnlyNulls();
    }

    @Test
    @DisplayName("сбой нарезки пробрасывается — задание уйдёт в ERROR")
    void splitFailurePropagates() {
        HintPipeline pipeline = new HintPipeline(
                solver(SOLVE_OK, "{\"hints\": []}"), new FakeAi("critic-model", p -> VERDICTS), prompts, parser);

        assertThatThrownBy(() -> pipeline.process(TASK)).isInstanceOf(ModelOutputException.class);
    }

    private static final class FakeAi implements ChatModel {
        private final String model;
        private final Function<String, String> answer;
        private final List<String> prompts = new ArrayList<>();

        FakeAi(String model, Function<String, String> answer) {
            this.model = model;
            this.answer = answer;
        }

        @Override
        public String complete(String prompt) {
            prompts.add(prompt);
            return answer.apply(prompt);
        }

        @Override
        public String provider() {
            return "fake";
        }

        @Override
        public String model() {
            return model;
        }
    }
}
