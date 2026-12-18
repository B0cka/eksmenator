package com.B0cka.hints.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestTemplate;

import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("OpenAiCompatibleChatModel тесты")
class OpenAiCompatibleChatModelTest {

    private static final String URL = "https://llm.test/v1/chat/completions";
    private static final String OK = """
            {"choices":[{"message":{"role":"assistant","content":"готово","reasoning_content":"думаю..."},
             "finish_reason":"stop"}]}""";

    private final ObjectMapper mapper = new ObjectMapper();
    private RestTemplate restTemplate;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        restTemplate = new RestTemplate();
        server = MockRestServiceServer.bindTo(restTemplate).build();
    }

    private OpenAiCompatibleChatModel model(Consumer<ProviderProperties> customize) {
        ProviderProperties p = new ProviderProperties();
        p.setProvider("test");
        p.setBaseUrl("https://llm.test/v1");
        p.setApiKey("sk-test");
        p.setModel("model-x");
        p.setMaxTokens(1000);
        p.setRetryDelayMs(1);
        customize.accept(p);
        return new OpenAiCompatibleChatModel(p, restTemplate, mapper);
    }

    private RequestMatcher body(Consumer<JsonNode> check) {
        return request -> check.accept(mapper.readTree(((MockClientHttpRequest) request).getBodyAsString()));
    }

    @Test
    @DisplayName("тело запроса: model, messages, max_tokens; temperature только если задана; extra-body; Bearer")
    void requestBody() {
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer sk-test"))
                .andExpect(body(json -> {
                    assertThat(json.path("model").asText()).isEqualTo("model-x");
                    assertThat(json.path("messages").get(0).path("role").asText()).isEqualTo("user");
                    assertThat(json.path("messages").get(0).path("content").asText()).isEqualTo("промпт");
                    assertThat(json.path("max_tokens").asInt()).isEqualTo(1000);
                    assertThat(json.path("stream").asBoolean()).isFalse();
                    assertThat(json.has("temperature")).isFalse();
                    assertThat(json.path("enable_thinking").asBoolean()).isFalse();
                }))
                .andRespond(withSuccess(OK, MediaType.APPLICATION_JSON));

        String content = model(p -> p.setExtraBody(Map.of("enable_thinking", false))).complete("промпт");

        assertThat(content).isEqualTo("готово");
        server.verify();
    }

    @Test
    @DisplayName("max-tokens-param: лимит уходит под заданным именем поля")
    void maxCompletionTokens() {
        server.expect(requestTo(URL))
                .andExpect(body(json -> {
                    assertThat(json.path("max_completion_tokens").asInt()).isEqualTo(1000);
                    assertThat(json.has("max_tokens")).isFalse();
                }))
                .andRespond(withSuccess(OK, MediaType.APPLICATION_JSON));

        model(p -> p.setMaxTokensParam("max_completion_tokens")).complete("промпт");
        server.verify();
    }

    @Test
    @DisplayName("temperature отправляется, если задана")
    void temperatureWhenSet() {
        server.expect(requestTo(URL))
                .andExpect(body(json -> assertThat(json.path("temperature").asDouble()).isEqualTo(0.1)))
                .andRespond(withSuccess(OK, MediaType.APPLICATION_JSON));

        model(p -> p.setTemperature(0.1)).complete("промпт");
        server.verify();
    }

    @Test
    @DisplayName("429 и 503 ретраятся, затем успех")
    void retriesTransientErrors() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(requestTo(URL)).andRespond(withSuccess(OK, MediaType.APPLICATION_JSON));

        assertThat(model(p -> {}).complete("промпт")).isEqualTo("готово");
        server.verify();
    }

    @Test
    @DisplayName("ретраи кончились — ModelCallException с кодом")
    void retriesExhausted() {
        server.expect(ExpectedCount.times(2), requestTo(URL)).andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThatThrownBy(() -> model(p -> p.setMaxRetries(1)).complete("промпт"))
                .isInstanceOf(ModelCallException.class)
                .hasMessageContaining("HTTP 502")
                .extracting(e -> ((ModelCallException) e).getStatusCode()).isEqualTo(502);
        server.verify();
    }

    @Test
    @DisplayName("401 не ретраится")
    void authNotRetried() {
        server.expect(ExpectedCount.once(), requestTo(URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> model(p -> {}).complete("промпт"))
                .isInstanceOf(ModelCallException.class)
                .hasMessageContaining("HTTP 401");
        server.verify();
    }

    @Test
    @DisplayName("пустой content (рассуждения съели лимит) — ошибка с finish_reason, без ретрая")
    void emptyContent() {
        server.expect(ExpectedCount.once(), requestTo(URL)).andRespond(withSuccess(
                "{\"choices\":[{\"message\":{\"content\":\"\"},\"finish_reason\":\"length\"}]}",
                MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> model(p -> {}).complete("промпт"))
                .isInstanceOf(ModelCallException.class)
                .hasMessageContaining("finish_reason=length");
        server.verify();
    }
}
