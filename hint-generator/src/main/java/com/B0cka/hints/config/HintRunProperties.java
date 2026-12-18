package com.B0cka.hints.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.List;

@Data
@Validated
@ConfigurationProperties(prefix = "hints.run")
public class HintRunProperties {

    @NotBlank
    private String subject = "math";

    @Positive
    private int limit = 20;
    private List<String> taskTypes = new ArrayList<>();

    private boolean skipFigures = true;
    private boolean dryRun = true;

    @NotBlank
    private String promptVersion = "v1";
    private boolean regenerate = false;
}
