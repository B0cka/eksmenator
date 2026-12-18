package com.B0cka.ege.service;

import com.B0cka.ege.dto.request.ProductEventRequest;
import com.B0cka.ege.repository.EntitlementRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProductTelemetryService {
    private final NamedParameterJdbcTemplate jdbc;
    private final EntitlementRepository entitlements;
    private final TaskHintService hints;

    public void collect(String userId, ProductEventRequest event) {
        if (event.source().equals("analysis") != event.eventType().equals("PRO_FEATURE_USED")) bad();
        if (event.grade() != null && event.grade() != 9 && event.grade() != 11) bad();
        Long taskId = null;
        String version = null;
        if (event.eventType().equals("HINT_REVEALED")) {
            if (!event.source().equals("hint") || event.grade() == null || event.subject() == null
                    || event.taskRef() == null || event.hintLevel() == null) bad();
            var response = hints.getHints(event.grade(), event.taskRef(), event.subject());
            if (response.hints().stream().noneMatch(h -> h.level() == event.hintLevel()
                    && h.available() && !h.locked())) bad();
            var rows = jdbc.queryForList("""
                    SELECT t.id, concat(h.task_hash,':',h.prompt_version,':',h.updated_at) AS hint_version
                    FROM ege_tasks t JOIN task_hints h ON h.task_id=t.id
                    WHERE t.external_id=:ref AND t.grade=:grade AND t.subject=:subject AND h.level=:level
                    """, new MapSqlParameterSource("ref",event.taskRef()).addValue("grade",event.grade())
                    .addValue("subject",event.subject()).addValue("level",event.hintLevel()));
            if (rows.isEmpty()) bad();
            taskId = ((Number)rows.getFirst().get("id")).longValue();
            version = (String)rows.getFirst().get("hint_version");
        }
        var entitlement = entitlements.findByUserExternalId(userId)
                .filter(e -> e.getExpiresAt() != null && e.getExpiresAt().isAfter(Instant.now()));
        if (event.eventType().equals("PRO_FEATURE_USED") && entitlement.isEmpty()) bad();
        var p = new MapSqlParameterSource("id",event.eventId()).addValue("user",userId)
                .addValue("type",event.eventType()).addValue("session",event.sessionId())
                .addValue("source",event.source()).addValue("campaign",event.campaign())
                .addValue("grade",event.grade()).addValue("subject",event.subject())
                .addValue("task",taskId).addValue("level",event.hintLevel()).addValue("version",version)
                .addValue("pro",entitlement.isPresent())
                .addValue("payment",entitlement.map(e -> e.getSourcePaymentId()).orElse(null));
        // Database uniqueness makes retries of the same client event idempotent.
        jdbc.update("""
                INSERT INTO product_events(event_id,user_id,event_type,session_id,source,campaign,grade,subject,
                    task_id,hint_level,hint_version,is_pro,payment_id)
                VALUES(:id,:user,:type,:session,:source,:campaign,:grade,:subject,:task,:level,:version,:pro,:payment)
                ON CONFLICT DO NOTHING
                """,p);
    }

    public void checkout(String user, UUID paymentId, long planId, String source, UUID session, String campaign) {
        if (paymentId == null) return;
        // Called after the payment service commits. A telemetry outage must not break checkout.
        try {
            jdbc.update("""
                    INSERT INTO product_events(event_id,user_id,event_type,source,payment_id,plan_id,session_id,campaign)
                    VALUES(:id,:user,'CHECKOUT_CREATED',:source,:payment,:plan,:session,:campaign)
                    ON CONFLICT DO NOTHING
                    """,new MapSqlParameterSource("id",UUID.randomUUID()).addValue("user",user)
                    .addValue("source",source == null ? "pricing" : source).addValue("payment",paymentId)
                    .addValue("plan",planId).addValue("session",session).addValue("campaign",campaign));
        } catch (RuntimeException ex) {
            log.warn("Checkout telemetry unavailable: {}", ex.getClass().getSimpleName());
        }
    }
    private static void bad() { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid metric event"); }
}
