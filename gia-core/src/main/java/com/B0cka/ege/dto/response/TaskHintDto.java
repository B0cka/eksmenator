package com.B0cka.ege.dto.response;

import com.B0cka.ege.enums.HintLockReason;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * @param revealed открыта сегодня (или лимиты не действуют) — только тогда приходит body
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record TaskHintDto(
        int level,
        boolean available,
        boolean revealed,
        boolean locked,
        HintLockReason lockReason,
        String body
) {}
