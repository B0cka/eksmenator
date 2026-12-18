package com.B0cka.hints.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("HintsAiProperties тесты")
class HintsAiPropertiesTest {

    private static ProviderProperties provider(String model) {
        ProviderProperties p = new ProviderProperties();
        p.setBaseUrl("https://llm.test/v1");
        p.setApiKey("sk-test");
        p.setModel(model);
        return p;
    }

    private static HintsAiProperties props(ProviderProperties solver, ProviderProperties critic) {
        HintsAiProperties props = new HintsAiProperties();
        props.setSolver(solver);
        props.setCritic(critic);
        return props;
    }

    @Test
    @DisplayName("две разные модели — ок")
    void valid() {
        assertThatCode(() -> props(provider("a"), provider("b")).validate()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("критик той же моделью — ошибка")
    void sameModel() {
        assertThatThrownBy(() -> props(provider("a"), provider("a")).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("другой моделью");
    }

    @Test
    @DisplayName("та же модель допускается только явным allow-same-model")
    void sameModelAllowedExplicitly() {
        HintsAiProperties props = props(provider("a"), provider("a"));
        props.setAllowSameModel(true);
        assertThatCode(props::validate).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("пустой ключ или base-url — ошибка с указанием роли и поля")
    void missingFields() {
        ProviderProperties noKey = provider("b");
        noKey.setApiKey(" ");
        assertThatThrownBy(() -> props(provider("a"), noKey).validate())
                .hasMessageContaining("hints.ai.critic.api-key");

        ProviderProperties noUrl = provider("a");
        noUrl.setBaseUrl(null);
        assertThatThrownBy(() -> props(noUrl, provider("b")).validate())
                .hasMessageContaining("hints.ai.solver.base-url");
    }
}
