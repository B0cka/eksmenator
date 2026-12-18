package com.B0cka.hints.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
public class OpenAiCompatibleChatModel implements ChatModel {

    private static final int PREVIEW = 300;

    private final ProviderProperties provider;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final AiUsageRecorder recorder;

    public OpenAiCompatibleChatModel(ProviderProperties provider, RestTemplate restTemplate, ObjectMapper objectMapper) {
        this(provider, restTemplate, objectMapper, null);
    }

    public OpenAiCompatibleChatModel(ProviderProperties provider, RestTemplate restTemplate, ObjectMapper objectMapper,
                                     AiUsageRecorder recorder) {
        this.provider = provider;
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.recorder = recorder;
    }

    @Override
    public String provider() {
        return provider.getProvider();
    }

    @Override
    public String model() {
        return provider.getModel();
    }

    @Override
    public String complete(String prompt) {
        HttpEntity<String> request = new HttpEntity<>(requestBody(prompt), headers());
        String url = provider.getBaseUrl() + provider.getEndpoint();

        long delayMs = provider.getRetryDelayMs();
        for (int attempt = 1; ; attempt++) {
            java.time.Instant started = java.time.Instant.now();
            long startNanos = System.nanoTime();
            String response = null;
            String status = "ERROR";
            Integer httpStatus = null;
            try {
                long start = System.currentTimeMillis();
                String raw = restTemplate.postForObject(url, request, String.class);
                response = raw;
                httpStatus = 200;
                log.info("[{}] {}: ответ за {} мс, попытка {}",
                        provider.getProvider(), provider.getModel(), System.currentTimeMillis() - start, attempt);
                String result = content(raw);
                status = "SUCCESS";
                return result;
            } catch (ModelCallException e) {
                status = "INVALID_RESPONSE";
                if (!e.isRetryable() || attempt > provider.getMaxRetries()) {
                    throw e;
                }
                log.warn("[{}] {}: {} — повтор через {} мс", provider.getProvider(), provider.getModel(), e.getMessage(), delayMs);
            } catch (HttpStatusCodeException e) {
                int code = e.getStatusCode().value();
                httpStatus = code;
                response = e.getResponseBodyAsString();
                status = "HTTP_ERROR";
                boolean retryable = ModelCallException.isRetryableStatus(code);
                String message = "HTTP " + code + ": " + preview(e.getResponseBodyAsString());
                if (!retryable || attempt > provider.getMaxRetries()) {
                    throw new ModelCallException(message, code, retryable, e);
                }
                log.warn("[{}] {}: {} — повтор через {} мс", provider.getProvider(), provider.getModel(), message, delayMs);
            } catch (ResourceAccessException e) {
                status = "NETWORK_ERROR";
                if (attempt > provider.getMaxRetries()) {
                    throw new ModelCallException("сеть: " + e.getMessage(), -1, true, e);
                }
                log.warn("[{}] {}: сеть ({}) — повтор через {} мс", provider.getProvider(), provider.getModel(), e.getMessage(), delayMs);
            } finally {
                if (recorder != null) recorder.record(provider,response,started,
                        (System.nanoTime()-startNanos)/1_000_000,attempt,status,httpStatus);
            }
            sleep(delayMs);
            delayMs *= 2;
        }
    }

    private String requestBody(String prompt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", provider.getModel());
        body.put("messages", List.of(Map.of("role", "user", "content", prompt)));
        body.put(provider.getMaxTokensParam(), provider.getMaxTokens());
        body.put("stream", false);
        if (provider.getTemperature() != null) {
            body.put("temperature", provider.getTemperature());
        }
        body.putAll(provider.getExtraBody());
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new ModelCallException("не удалось собрать тело запроса", -1, false, e);
        }
    }

    private HttpHeaders headers() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(provider.getApiKey());
        return headers;
    }

    private String content(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ModelCallException("пустой ответ", -1, true, null);
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(raw);
        } catch (JsonProcessingException e) {
            throw new ModelCallException("ответ не JSON: " + preview(raw), -1, false, e);
        }
        JsonNode choice = root.path("choices").path(0);
        String content = choice.path("message").path("content").asText("");
        if (content.isBlank()) {
            String finish = choice.path("finish_reason").asText("?");
            throw new ModelCallException("пустой content (finish_reason=" + finish + ")", -1, false, null);
        }
        return content;
    }

    private static String preview(String s) {
        if (s == null) return "";
        return s.length() <= PREVIEW ? s : s.substring(0, PREVIEW) + "…";
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelCallException("прервано", -1, false, e);
        }
    }
}
