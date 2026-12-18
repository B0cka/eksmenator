package com.B0cka.hints.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("ModelJson тесты")
class ModelJsonTest {

    @Test
    @DisplayName("```json блок после рассуждений")
    void jsonBlock() {
        assertThat(ModelJson.extract("Решение...\n```json\n{\"answer\": \"5\"}\n```\nГотово"))
                .isEqualTo("{\"answer\": \"5\"}");
    }

    @Test
    @DisplayName("блок без тега; блоки без JSON пропускаются")
    void genericBlock() {
        assertThat(ModelJson.extract("```\nx = 5\n```\n```\n[1, 2]\n```")).isEqualTo("[1, 2]");
    }

    @Test
    @DisplayName("сырой JSON и JSON внутри текста; скобки в строках не сбивают баланс")
    void rawAndMixed() {
        assertThat(ModelJson.extract("  {\"a\": 1}  ")).isEqualTo("{\"a\": 1}");
        assertThat(ModelJson.extract("Вот: {\"t\": \"f(x) = {x} \\\"}\\\"\", \"n\": [1]} — всё"))
                .isEqualTo("{\"t\": \"f(x) = {x} \\\"}\\\"\", \"n\": [1]}");
    }

    @Test
    @DisplayName("нет JSON — null")
    void none() {
        assertThat(ModelJson.extract("просто текст")).isNull();
        assertThat(ModelJson.extract("{ не закрыто")).isNull();
        assertThat(ModelJson.extract(" ")).isNull();
        assertThat(ModelJson.extract(null)).isNull();
    }
}
