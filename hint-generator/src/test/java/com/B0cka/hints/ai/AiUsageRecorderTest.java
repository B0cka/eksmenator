package com.B0cka.hints.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.assertj.core.api.Assertions.assertThat;

class AiUsageRecorderTest {
    private ProviderProperties prices() {
        var p=new ProviderProperties(); p.setModel("model");p.setCurrency("USD");p.setPriceVersion("test-v1");
        p.setInputPricePerMillion(new BigDecimal("2"));p.setOutputPricePerMillion(new BigDecimal("8"));return p;
    }
    @Test void capturesCachedAndReasoningWithoutDoubleCounting() throws Exception {
        var usage=AiUsageRecorder.parseUsage(new ObjectMapper().readTree("""
            {"usage":{"prompt_tokens":1000,"completion_tokens":200,"prompt_cache_hit_tokens":400,
            "completion_tokens_details":{"reasoning_tokens":150}}}
            """));
        var p=prices(); p.setCachedInputPricePerMillion(new BigDecimal("0.5"));
        assertThat(usage.reasoning()).isEqualTo(150L);
        assertThat(AiUsageRecorder.estimate(usage,p,"model")).isEqualByComparingTo("0.003");
    }
    @Test void unknownIsNotZeroAndModelPriceMismatchIsNotEstimated() {
        var p=prices();
        assertThat(AiUsageRecorder.estimate(new AiUsageRecorder.Usage(null,null,null,null),p,"model")).isNull();
        assertThat(AiUsageRecorder.estimate(new AiUsageRecorder.Usage(100L,20L,null,null),p,"another")).isNull();
        p.setCachedInputPricePerMillion(BigDecimal.ZERO);
        assertThat(AiUsageRecorder.estimate(new AiUsageRecorder.Usage(100L,20L,null,null),p,"model")).isNull();
    }
}
