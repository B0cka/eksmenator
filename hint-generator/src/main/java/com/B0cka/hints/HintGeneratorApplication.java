package com.B0cka.hints;

import com.B0cka.hints.ai.HintsAiProperties;
import com.B0cka.hints.config.HintRunProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties({HintRunProperties.class, HintsAiProperties.class})
public class HintGeneratorApplication {

    public static void main(String[] args) {
        // Разовый процесс: после HintGenerationRunner контекст закрывается и JVM выходит
        System.exit(SpringApplication.exit(SpringApplication.run(HintGeneratorApplication.class, args)));
    }
}
