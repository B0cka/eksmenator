package com.B0cka.hints.pipeline;

import com.B0cka.hints.pipeline.ModelOutputParser.CriticVerdict;
import com.B0cka.hints.pipeline.ModelOutputParser.HintDraft;
import com.B0cka.hints.pipeline.ModelOutputParser.Verdict;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("ModelOutputParser тесты")
class ModelOutputParserTest {

    private final ModelOutputParser parser = new ModelOutputParser(new ObjectMapper());

    @Test
    @DisplayName("solve: рассуждения + json-блок")
    void parseSolve() {
        var out = parser.parseSolve("""
                cos A = AC/AB ...
                ```json
                {"solution": " AC = 9, cos A = 0,9 ", "answer": " 0.9 "}
                ```
                """);
        assertThat(out.answer()).isEqualTo("0.9");
        assertThat(out.solution()).isEqualTo("AC = 9, cos A = 0,9");
    }

    @Test
    @DisplayName("solve: без answer — ошибка формата")
    void parseSolveWithoutAnswer() {
        assertThatThrownBy(() -> parser.parseSolve("{\"solution\": \"...\"}"))
                .isInstanceOf(ModelOutputException.class);
        assertThatThrownBy(() -> parser.parseSolve("ответ 5"))
                .isInstanceOf(ModelOutputException.class)
                .hasMessageContaining("нет JSON");
    }

    @Test
    @DisplayName("split: три уровня сортируются по level")
    void parseHints() {
        List<HintDraft> hints = parser.parseHints("""
                {"hints": [{"level": 3, "text": "c"}, {"level": 1, "text": " a "}, {"level": 2, "text": "b"}]}
                """);
        assertThat(hints).extracting(HintDraft::level).containsExactly(1, 2, 3);
        assertThat(hints.get(0).text()).isEqualTo("a");
    }

    @Test
    @DisplayName("split: нехватка, повтор, лишний уровень, пустой текст — ошибка")
    void parseHintsInvalid() {
        assertThatThrownBy(() -> parser.parseHints(
                "{\"hints\": [{\"level\": 1, \"text\": \"a\"}, {\"level\": 2, \"text\": \"b\"}]}"))
                .isInstanceOf(ModelOutputException.class).hasMessageContaining("1–3");
        assertThatThrownBy(() -> parser.parseHints(
                "{\"hints\": [{\"level\": 1, \"text\": \"a\"}, {\"level\": 1, \"text\": \"b\"}, {\"level\": 3, \"text\": \"c\"}]}"))
                .isInstanceOf(ModelOutputException.class).hasMessageContaining("повторяется");
        assertThatThrownBy(() -> parser.parseHints(
                "{\"hints\": [{\"level\": 4, \"text\": \"a\"}]}"))
                .isInstanceOf(ModelOutputException.class).hasMessageContaining("level 4");
        assertThatThrownBy(() -> parser.parseHints(
                "{\"hints\": [{\"level\": 1, \"text\": \" \"}]}"))
                .isInstanceOf(ModelOutputException.class).hasMessageContaining("пустой");
    }

    @Test
    @DisplayName("critic: неизвестные вердикты и уровни пропускаются, регистр не важен")
    void parseVerdicts() {
        Map<Integer, Verdict> verdicts = parser.parseVerdicts("""
                ```json
                {"verdicts": [
                  {"level": 1, "verdict": "ok", "note": ""},
                  {"level": 2, "verdict": "SPOILER", "note": " называет 0.9 "},
                  {"level": 3, "verdict": "MAYBE"},
                  {"level": 7, "verdict": "OK"}
                ]}
                ```
                """);
        assertThat(verdicts).containsOnlyKeys(1, 2);
        assertThat(verdicts.get(1)).isEqualTo(new Verdict(CriticVerdict.OK, null));
        assertThat(verdicts.get(2)).isEqualTo(new Verdict(CriticVerdict.SPOILER, "называет 0.9"));
    }
}
