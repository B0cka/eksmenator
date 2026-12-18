package com.B0cka.ege.enums;

/** Кто упёрся в лимит — от этого зависит призыв на фронте. */
public enum HintQuotaTier {
    /** Гость (нет ROLE_CONUSER и нет Pro) — призыв зарегистрироваться. */
    ANONYMOUS,
    /** Зарегистрированный без Pro — призыв купить Pro. */
    REGISTERED,
    /** Pro — приходи завтра. */
    PRO,
    /** GOD_MODE или лимиты выключены. */
    UNLIMITED
}
