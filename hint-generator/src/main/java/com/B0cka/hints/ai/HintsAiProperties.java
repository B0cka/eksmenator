package com.B0cka.hints.ai;

import jakarta.annotation.PostConstruct;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Две роли: solver решает задание и режет решение на подсказки, critic проверяет подсказки.
 * Значения — из env HINTS_SOLVER_* / HINTS_CRITIC_* (см. application.yaml).
 */
@Slf4j
@Data
@ConfigurationProperties(prefix = "hints.ai")
public class HintsAiProperties {

    private ProviderProperties solver = new ProviderProperties();
    private ProviderProperties critic = new ProviderProperties();
    private boolean allowSameModel = false;

    @PostConstruct
    void validate() {
        requireFields("solver", solver);
        requireFields("critic", critic);
        if (solver.getModel().equals(critic.getModel())) {
            if (!allowSameModel) {
                throw invalid("critic должен быть другой моделью, чем solver (сейчас обе: " + solver.getModel()
                        + "); для пробного прогона — hints.ai.allow-same-model=true");
            }
            log.warn("⚠ solver и critic — одна модель ({}): проверка на спойлер слабее, только для пробного прогона",
                    solver.getModel());
        }
    }

    private static void requireFields(String role, ProviderProperties p) {
        require(role, "base-url", p.getBaseUrl());
        require(role, "api-key", p.getApiKey());
        require(role, "model", p.getModel());
    }

    private static void require(String role, String field, String value) {
        if (value == null || value.isBlank()) {
            throw invalid("не задан hints.ai." + role + "." + field);
        }
    }

    private static IllegalStateException invalid(String message) {
        return new IllegalStateException("Конфигурация моделей: " + message);
    }
}
