package com.B0cka.ege.dto.response;

import com.B0cka.ege.enums.HintLockReason;

/** Тело отказа в открытии (403/429). Отказ ничего не списывает. */
public record HintRevealDenied(
        String taskId,
        int level,
        HintLockReason reason,
        HintQuotaDto quota
) {}
