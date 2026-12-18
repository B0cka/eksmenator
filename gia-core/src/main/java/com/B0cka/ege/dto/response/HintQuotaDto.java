package com.B0cka.ege.dto.response;

import com.B0cka.ege.enums.HintQuotaTier;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Состояние суточной квоты подсказок. Для UNLIMITED limit, remaining и resetsAt — null.
 *
 * @param resetsAt ISO-8601 со смещением, например 2026-09-29T00:00:00+03:00
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record HintQuotaDto(
        HintQuotaTier tier,
        Integer limit,
        int used,
        Integer remaining,
        String resetsAt
) {}
