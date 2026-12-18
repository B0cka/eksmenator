package com.B0cka.ege.enums;

/** Порядок важности: ALREADY_ANSWERED > PRO_REQUIRED > DAILY_LIMIT. */
public enum HintLockReason {
    PRO_REQUIRED,
    ALREADY_ANSWERED,
    /** Суточный лимит открытий исчерпан; уже открытые сегодня подсказки остаются видны. */
    DAILY_LIMIT
}
