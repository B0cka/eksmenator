package com.B0cka.hints.pipeline;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("FormatGuard тесты")
class FormatGuardTest {

    @Test
    @DisplayName("юникод-математика проходит")
    void unicodeMathPasses() {
        assertThat(FormatGuard.violations("Замени 8 на 2³, получишь 2⁽²⁷⁻³ˣ⁾ = 2⁶; √(x² + y²) ≤ 5, угол ∠A = 60°."))
                .isEmpty();
        assertThat(FormatGuard.violations("Это 2 в степени (27 − 3x).")).isEmpty();
        assertThat(FormatGuard.violations(null)).isEmpty();
    }

    @Test
    @DisplayName("каретка — нарушение (случай 2BDA84)")
    void caret() {
        assertThat(FormatGuard.violations("После преобразования получи уравнение 2^(27−3x) = 2⁶."))
                .containsExactly("степень через ^ вместо надстрочных символов");
    }

    @Test
    @DisplayName("LaTeX-команды и $ — нарушения, причины перечисляются все")
    void latex() {
        assertThat(FormatGuard.violations("Используй $\\frac{a}{b}$ и x^2"))
                .containsExactly("степень через ^ вместо надстрочных символов", "LaTeX-команда", "символ $ (LaTeX)");
        assertThat(FormatGuard.violations("\\sqrt{19}")).containsExactly("LaTeX-команда");
    }
}
