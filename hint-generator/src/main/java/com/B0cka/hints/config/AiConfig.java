package com.B0cka.hints.config;

import com.B0cka.hints.ai.ChatModel;
import com.B0cka.hints.ai.HintsAiProperties;
import com.B0cka.hints.ai.OpenAiCompatibleChatModel;
import com.B0cka.hints.ai.ProviderProperties;
import com.B0cka.hints.ai.AiUsageRecorder;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

@Configuration
public class AiConfig {

    @Bean
    public ChatModel solverModel(HintsAiProperties ai, ObjectMapper objectMapper, AiUsageRecorder recorder) {
        return chatModel(ai.getSolver(), objectMapper, recorder);
    }

    @Bean
    public ChatModel criticModel(HintsAiProperties ai, ObjectMapper objectMapper, AiUsageRecorder recorder) {
        return chatModel(ai.getCritic(), objectMapper, recorder);
    }

    private static ChatModel chatModel(ProviderProperties provider, ObjectMapper objectMapper, AiUsageRecorder recorder) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(provider.getConnectTimeoutSec() * 1000);
        factory.setReadTimeout(provider.getReadTimeoutSec() * 1000);
        return new OpenAiCompatibleChatModel(provider, new RestTemplate(factory), objectMapper, recorder);
    }
}
