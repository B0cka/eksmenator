package com.B0cka.hints.ai;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

@Data
public class ProviderProperties {

    private String provider;

    private String baseUrl;
    private String endpoint = "/chat/completions";

    private String apiKey;
    private String model;
    private int maxTokens = 4096;
    private String maxTokensParam = "max_tokens";
    private Double temperature;
    private Map<String, Object> extraBody = new LinkedHashMap<>();

    private int connectTimeoutSec = 30;
    private int readTimeoutSec = 300;

    private int maxRetries = 3;
    private long retryDelayMs = 2000;
    private java.math.BigDecimal inputPricePerMillion;
    private java.math.BigDecimal cachedInputPricePerMillion;
    private java.math.BigDecimal outputPricePerMillion;
    private String currency;
    private String priceVersion;
}
