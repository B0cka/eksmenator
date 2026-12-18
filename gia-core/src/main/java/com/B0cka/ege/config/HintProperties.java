package com.B0cka.ege.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.validation.annotation.Validated;

/** Configurable as hints.free-max-level in application.properties (0 disables free levels). */
@Data
@Validated
@Configuration(proxyBeanMethods = false)
@ConfigurationProperties(prefix = "hints")
public class HintProperties {

    @Min(0)
    @Max(3)
    private int freeMaxLevel = 1;
}
