package com.B0cka.ege.dto.response;

/**
 * @param charged true — это открытие списало подсказку; false — повторный просмотр сегодня или без лимита
 */
public record HintRevealResponse(
        String taskId,
        int level,
        String body,
        boolean charged,
        HintQuotaDto quota
) {}
