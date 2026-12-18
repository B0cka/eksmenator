package com.B0cka.hints.model;

/** hint_generation_log.outcome (CHECK ck_hint_generation_log_outcome). */
public enum GenerationOutcome {
    HINTS_WRITTEN,
    /** Решение модели не сошлось с ege_tasks.answer — подсказки не пишем. */
    ANSWER_MISMATCH,
    /** Сбой модели/разбора; такие задания берутся в следующий прогон заново. */
    ERROR
}
