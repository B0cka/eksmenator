package com.B0cka.common.answer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("AnswerMatcher тесты")
class AnswerMatcherTest {

    @Nested
    @DisplayName("math: числовое сравнение")
    class MathNumbers {

        @ParameterizedTest(name = "{0} = {1}")
        @CsvSource(delimiter = '|', value = {
                "0.9    | 0,9",
                "0.9    | 0.90",
                "0.9    | ' 0,9 '",
                "5      | 5.0",
                "5      | 5,",
                "0.5    | ,5",
                "-3     | −3",
                "-3     | - 3",
                "0.0189 | 0,0189",
                "1000   | 1 000",
                "1000   | '1 000'",
        })
        @DisplayName("равные значения в разной записи совпадают")
        void equalValues(String expected, String actual) {
            assertThat(AnswerMatcher.matches("math", expected, actual)).isTrue();
        }

        @ParameterizedTest(name = "{0} ≠ {1}")
        @CsvSource(delimiter = '|', value = {
                "0.9  | 0.09",
                "-3   | 3",
                "12   | 21",   // перестановка цифр в числе — это другое число
                "1000 | 1e3",  // экспоненту не принимаем
                "0.5  | 1/2",  // дроби не принимаем, как и форма ФИПИ
                "0.9  | abc",
                "0.9  | ''",
        })
        @DisplayName("разные значения и не-числа не совпадают")
        void differentValues(String expected, String actual) {
            assertThat(AnswerMatcher.matches("math", expected, actual)).isFalse();
        }

        @Test
        @DisplayName("эталон не число → строковое сравнение без регистра и пробелов")
        void nonNumericExpectedFallsBackToString() {
            assertThat(AnswerMatcher.matches("math", "(1;2)", "( 1 ; 2 )")).isTrue();
            assertThat(AnswerMatcher.matches("math", "(1;2)", "(2;1)")).isFalse();
        }
    }

    @Nested
    @DisplayName("остальные предметы: поведение прежнего VariantServiceImpl.normalizeAnswer")
    class OtherSubjects {

        @Test
        @DisplayName("регистр и пробелы игнорируются")
        void caseAndSpacesIgnored() {
            assertThat(AnswerMatcher.matches("rus", "42", " 4 2 ")).isTrue();
            assertThat(AnswerMatcher.matches("rus", "Призвать", "пРИЗВАТЬ")).isTrue();
        }

        @Test
        @DisplayName("порядок цифр важен, запятая ≠ точка, ё ≠ е — как было")
        void unchangedStrictness() {
            assertThat(AnswerMatcher.matches("rus", "245", "524")).isFalse();
            assertThat(AnswerMatcher.matches("rus", "1,2", "1.2")).isFalse();
            assertThat(AnswerMatcher.matches("rus", "ещё", "еще")).isFalse();
        }

        @Test
        @DisplayName("числовое сравнение только для math")
        void numericOnlyForMath() {
            assertThat(AnswerMatcher.matches("rus", "0.9", "0,9")).isFalse();
            assertThat(AnswerMatcher.matches(null, "0.9", "0,9")).isFalse();
        }
    }

    @Nested
    @DisplayName("пустые значения")
    class Blanks {

        @Test
        @DisplayName("пустой эталон никогда не совпадает")
        void blankExpectedNeverMatches() {
            assertThat(AnswerMatcher.matches("rus", null, null)).isFalse();
            assertThat(AnswerMatcher.matches("rus", "", "")).isFalse();
            assertThat(AnswerMatcher.matches("math", "  ", "0")).isFalse();
        }

        @Test
        @DisplayName("null в ответе ученика не совпадает")
        void nullActualNeverMatches() {
            assertThat(AnswerMatcher.matches("math", "0.9", null)).isFalse();
            assertThat(AnswerMatcher.matches("rus", "42", null)).isFalse();
        }
    }
}
