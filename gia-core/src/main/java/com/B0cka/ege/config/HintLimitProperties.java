package com.B0cka.ege.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.validation.annotation.Validated;

import java.time.ZoneId;

/**
 * Суточные лимиты открытия подсказок (hints.limits.*). Сутки — по zone, сброс в полночь.
 * Гость и зарегистрированный считаются раздельно: траты гостем не уменьшают лимит после регистрации.
 */
@Data
@Validated
@Configuration(proxyBeanMethods = false)
@ConfigurationProperties(prefix = "hints.limits")
public class HintLimitProperties {

    /** false — лимиты выключены: подсказки открываются как раньше, ничего не считается. */
    private boolean enabled = true;

    @Min(0)
    private int anonymousDaily = 8;

    @Min(0)
    private int registeredDaily = 20;

    @Min(0)
    private int proDaily = 200;

    @NotNull
    private ZoneId zone = ZoneId.of("Europe/Moscow");

    /** Сколько дней хранить записи гостей (журнал открытий и упоров в лимит). */
    @Min(1)
    private int anonymousRetentionDays = 30;

    /** Ключ HMAC для идентификаторов в таблицах лимитов: сырые id туда не пишутся. */
    @NotBlank
    private String hashSecret;
}
