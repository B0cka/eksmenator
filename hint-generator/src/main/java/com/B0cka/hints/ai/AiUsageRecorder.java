package com.B0cka.hints.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.B0cka.hints.model.TaskResult;
import com.B0cka.hints.model.HintStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Component;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class AiUsageRecorder {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public record Usage(Long input,Long output,Long cached,Long reasoning) {}
    static Long number(JsonNode n) { return n.isIntegralNumber() && n.canConvertToLong() && n.longValue()>=0 ? n.longValue() : null; }
    public static Usage parseUsage(JsonNode root) {
        var u=root.path("usage");
        Long cached=number(u.path("prompt_cache_hit_tokens"));
        if(cached==null) cached=number(u.path("prompt_tokens_details").path("cached_tokens"));
        return new Usage(number(u.path("prompt_tokens")),number(u.path("completion_tokens")),cached,
                number(u.path("completion_tokens_details").path("reasoning_tokens")));
    }
    public static BigDecimal estimate(Usage u,ProviderProperties p,String actualModel) {
        if(u.input()==null || u.output()==null || p.getInputPricePerMillion()==null || p.getOutputPricePerMillion()==null
                || p.getPriceVersion()==null || p.getCurrency()==null || !p.getCurrency().matches("[A-Z]{3}")
                || (actualModel!=null && !actualModel.equals(p.getModel()))) return null;
        var input=p.getInputPricePerMillion(); var output=p.getOutputPricePerMillion();
        var cachedRate=p.getCachedInputPricePerMillion()==null ? input : p.getCachedInputPricePerMillion();
        if(input.signum()<0 || output.signum()<0 || cachedRate.signum()<0) return null;
        if(u.cached()==null && cachedRate.compareTo(input)!=0) return null;
        long cached=u.cached()==null ? 0 : u.cached();
        if(cached>u.input()) return null;
        return input.multiply(BigDecimal.valueOf(u.input()-cached))
                .add(cachedRate.multiply(BigDecimal.valueOf(cached)))
                .add(output.multiply(BigDecimal.valueOf(u.output())))
                .divide(BigDecimal.valueOf(1_000_000),10,RoundingMode.HALF_UP);
    }
    public void record(ProviderProperties provider,String raw,Instant started,long duration,int attempt,String status,Integer http) {
        var c=AiCallContext.current();
        if(c==null) return;
        try {
            JsonNode root=mapper.createObjectNode();
            if(raw!=null) { try { root=mapper.readTree(raw); } catch(Exception ignored) { /* Unknown usage. */ } }
            if(root==null) root=mapper.createObjectNode();
            Usage usage=parseUsage(root);
            String actual=root.path("model").isTextual() ? root.path("model").asText() : null;
            String requestId=root.path("id").isTextual() ? root.path("id").asText() : null;
            var p=new MapSqlParameterSource("id",UUID.randomUUID()).addValue("run",c.runId())
                    .addValue("task",c.taskId()).addValue("version",c.promptVersion()).addValue("dry",c.dryRun())
                    .addValue("stage",c.stage()).addValue("provider",provider.getProvider())
                    .addValue("requested",provider.getModel()).addValue("actual",truncate(actual,255))
                    .addValue("request",truncate(requestId,255)).addValue("start",java.sql.Timestamp.from(started))
                    .addValue("duration",duration).addValue("attempt",attempt).addValue("status",status).addValue("http",http)
                    .addValue("input",usage.input()).addValue("output",usage.output()).addValue("cached",usage.cached())
                    .addValue("reasoning",usage.reasoning()).addValue("cost",estimate(usage,provider,actual))
                    .addValue("currency",provider.getCurrency()).addValue("price",provider.getPriceVersion())
                    .addValue("ir",provider.getInputPricePerMillion()).addValue("cr",provider.getCachedInputPricePerMillion())
                    .addValue("or",provider.getOutputPricePerMillion());
            jdbc.update("""
                INSERT INTO ai_call_usage(id,run_id,task_id,prompt_version,dry_run,stage,provider,requested_model,
                    actual_model,provider_request_id,started_at,duration_ms,attempt,status,http_status,
                    input_tokens,output_tokens,cached_input_tokens,reasoning_tokens,estimated_cost,currency,price_version,
                    input_rate,cached_input_rate,output_rate)
                VALUES(:id,:run,:task,:version,:dry,:stage,:provider,:requested,:actual,:request,:start,:duration,
                    :attempt,:status,:http,:input,:output,:cached,:reasoning,:cost,:currency,:price,:ir,:cr,:or)
                """,p);
        } catch(RuntimeException ex) { log.warn("AI usage ledger unavailable: {}",ex.getClass().getSimpleName()); }
    }
    public void result(UUID run,long task,boolean dry,TaskResult result) {
        try {
            jdbc.update("""
                INSERT INTO ai_generation_results(run_id,task_id,dry_run,outcome,verified_levels)
                VALUES(:run,:task,:dry,:outcome,:verified) ON CONFLICT DO NOTHING
                """,new MapSqlParameterSource("run",run).addValue("task",task).addValue("dry",dry)
                    .addValue("outcome",result.outcome().name()).addValue("verified",
                            result.hints().stream().filter(h->h.status()==HintStatus.VERIFIED).count()));
        } catch(RuntimeException ex) { log.warn("AI result ledger unavailable: {}",ex.getClass().getSimpleName()); }
    }
    private static String truncate(String s,int length) { return s==null ? null : s.substring(0,Math.min(s.length(),length)); }
}
