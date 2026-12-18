package com.B0cka.hints.pipeline;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("SpoilerGuard тесты")
class SpoilerGuardTest {

    @ParameterizedTest(name = "[{0}] в «{1}» → {2}")
    @CsvSource(delimiter = '|', value = {
            "0.9  | Получаем cos A = 0,9.                          | true",
            "0.9  | Найди AC по теореме Пифагора.                  | false",
            "0.9  | AC = 9, раздели на 10                           | false",
            "12   | Осталось решить x − 12 = 0                      | true",
            "-12  | Корень равен 12 по модулю                       | true",
            "12   | Подставь 120 и 1,2 в формулу                    | false",
            "12   | Площадь равна 12.5                              | false",
            "0.25 | вероятность 0.250                                | true",
            "5    | Ответ: 5                                        | false",
            "-3   | x = −3                                          | false",
            "1000 | Сумма 1 000 рублей                              | false",
    })
    void containsAnswer(String answer, String hint, boolean expected) {
        assertThat(SpoilerGuard.containsAnswer("math", answer, hint)).isEqualTo(expected);
    }
}
