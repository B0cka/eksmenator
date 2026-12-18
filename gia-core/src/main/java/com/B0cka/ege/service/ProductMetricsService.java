package com.B0cka.ege.service;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ProductMetricsService {
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock flowClock;
    private static final ZoneId ZONE = ZoneId.of("Europe/Moscow");

    // The old attempt tables store local server timestamps; new telemetry uses timestamptz.
    static final String PRACTICE = """
        WITH practice AS (
            SELECT user_id,task_id,correct,solved_at AT TIME ZONE :server_zone AS at
            FROM solved_tasks st WHERE myself=true AND correct IS NOT NULL AND NOT EXISTS(
                SELECT 1 FROM users u JOIN user_roles r ON r.user_id=u.id
                WHERE u.external_id=st.user_id AND r.role='ROLE_GOD_MODE')
            UNION ALL
            SELECT s.user_id,a.task_id,a.correct,s.submitted_at AT TIME ZONE :server_zone
            FROM variant_submissions s JOIN variant_answers a ON a.submission_id=s.id
            WHERE a.correct IS NOT NULL AND NOT EXISTS(
                SELECT 1 FROM users u JOIN user_roles r ON r.user_id=u.id
                WHERE u.external_id=s.user_id AND r.role='ROLE_GOD_MODE')
        )
        """;

    public Map<String,Object> report(int days) {
        if(days < 1 || days > 90) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"days must be 1..90");
        Instant now=flowClock.instant();
        LocalDate today=now.atZone(ZONE).toLocalDate();
        Instant start=today.minusDays(days-1L).atStartOfDay(ZONE).toInstant();
        var p=new MapSqlParameterSource("start",java.sql.Timestamp.from(start))
                .addValue("end",java.sql.Timestamp.from(now)).addValue("zone",ZONE.getId())
                .addValue("server_zone",flowClock.getZone().getId())
                .addValue("today",today.toString()).addValue("first_day",today.minusDays(days-1L).toString());
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("from",start.toString()); result.put("to",now.toString()); result.put("timezone",ZONE.getId());
        result.put("summary",jdbc.queryForMap(PRACTICE+"""
            SELECT count(*) AS attempts,count(DISTINCT user_id) AS active_users,
              count(*) FILTER(WHERE correct) AS correct_attempts,
              (SELECT count(DISTINCT payment_id) FROM payment_callback_inbox
               WHERE event_type='payment.succeeded' AND paid_at>=:start AND paid_at<:end) AS payments,
              (SELECT count(DISTINCT uid) FROM payment_callback_inbox
               WHERE event_type='payment.succeeded' AND paid_at>=:start AND paid_at<:end) AS paying_users
            FROM practice WHERE at>=:start AND at<:end
            """,p));
        result.put("daily",jdbc.queryForList(PRACTICE+"""
            , dates AS (SELECT generate_series(CAST(:first_day AS date),CAST(:today AS date),interval '1 day')::date AS day),
            a AS (SELECT (at AT TIME ZONE :zone)::date AS day,count(*) AS attempts,
                count(DISTINCT user_id) AS active_users FROM practice WHERE at>=:start AND at<:end GROUP BY 1),
            e AS (SELECT (occurred_at AT TIME ZONE :zone)::date AS day,
                count(DISTINCT user_id) FILTER(WHERE event_type='PRO_OFFER_VIEWED') AS offers,
                count(*) FILTER(WHERE event_type='HINT_REVEALED') AS hints
                FROM product_events WHERE occurred_at>=:start AND occurred_at<:end GROUP BY 1),
            pay AS (SELECT (paid_at AT TIME ZONE :zone)::date AS day,count(DISTINCT payment_id) AS payments
                FROM payment_callback_inbox WHERE event_type='payment.succeeded' AND paid_at>=:start AND paid_at<:end GROUP BY 1),
            ai AS (SELECT (started_at AT TIME ZONE :zone)::date AS day,count(*) AS ai_calls,
                count(*) FILTER(WHERE estimated_cost IS NULL) AS unknown_cost_calls
                FROM ai_call_usage WHERE started_at>=:start AND started_at<:end GROUP BY 1)
            SELECT to_char(d.day,'YYYY-MM-DD') AS day,coalesce(a.attempts,0) AS attempts,
                coalesce(a.active_users,0) AS active_users,coalesce(e.offers,0) AS offers,
                coalesce(e.hints,0) AS hints,coalesce(pay.payments,0) AS payments,
                coalesce(ai.ai_calls,0) AS ai_calls,coalesce(ai.unknown_cost_calls,0) AS unknown_cost_calls
            FROM dates d LEFT JOIN a USING(day) LEFT JOIN e USING(day) LEFT JOIN pay USING(day) LEFT JOIN ai USING(day)
            ORDER BY d.day
            """,p));
        result.put("funnel",jdbc.queryForList("""
            WITH offers AS (
                SELECT user_id,source,min(occurred_at) AS at FROM product_events
                WHERE event_type='PRO_OFFER_VIEWED' AND NOT is_pro AND occurred_at>=:start AND occurred_at<:end
                GROUP BY user_id,source
            ), stages AS (
                SELECT o.*,c.clicked,x.checkout,x.paid FROM offers o
                LEFT JOIN LATERAL (SELECT min(occurred_at) AS clicked FROM product_events e
                    WHERE e.user_id=o.user_id AND e.source=o.source AND e.event_type='PRO_OFFER_CLICKED'
                    AND e.occurred_at>=o.at AND e.occurred_at<least(o.at+interval '7 days',:end)) c ON true
                LEFT JOIN LATERAL (
                    SELECT min(e.occurred_at) AS checkout,min(p.paid_at) AS paid
                    FROM product_events e LEFT JOIN payment_callback_inbox p ON p.payment_id=e.payment_id
                        AND p.uid=e.user_id AND p.event_type='payment.succeeded' AND p.paid_at>=e.occurred_at
                        AND p.paid_at<least(o.at+interval '7 days',:end)
                    WHERE e.user_id=o.user_id AND e.source=o.source AND e.event_type='CHECKOUT_CREATED'
                        AND e.occurred_at>=c.clicked AND e.occurred_at<least(o.at+interval '7 days',:end)
                ) x ON true
            )
            SELECT coalesce(source,'all') AS source,count(DISTINCT user_id) AS offered,
                count(DISTINCT user_id) FILTER(WHERE clicked IS NOT NULL) AS clicked,
                count(DISTINCT user_id) FILTER(WHERE checkout IS NOT NULL) AS checkout,
                count(DISTINCT user_id) FILTER(WHERE paid IS NOT NULL) AS paid,
                count(DISTINCT user_id) FILTER(WHERE at+interval '7 days'<=:end) AS mature_offers,
                count(DISTINCT user_id) FILTER(WHERE at+interval '7 days'<=:end AND paid IS NOT NULL) AS mature_paid
            FROM stages GROUP BY GROUPING SETS ((source),()) ORDER BY source
            """,p));
        result.put("retention",jdbc.queryForList(PRACTICE+"""
            , candidates AS (SELECT DISTINCT user_id FROM practice WHERE at>=:start AND at<:end),
            firsts AS (SELECT a.user_id,min((a.at AT TIME ZONE :zone)::date) AS day
                FROM practice a JOIN candidates c USING(user_id) WHERE a.at<:end GROUP BY a.user_id),
            cohort AS (SELECT * FROM firsts WHERE day>=CAST(:first_day AS date))
            SELECT n.day_number,count(*) FILTER(WHERE c.day+n.day_number<CAST(:today AS date)) AS eligible,
                count(*) FILTER(WHERE c.day+n.day_number<CAST(:today AS date) AND EXISTS(
                    SELECT 1 FROM practice a WHERE a.user_id=c.user_id
                    AND (a.at AT TIME ZONE :zone)::date=c.day+n.day_number AND a.at<:end)) AS returned
            FROM (VALUES(7),(30)) n(day_number) LEFT JOIN cohort c ON true GROUP BY n.day_number ORDER BY 1
            """,p));
        result.put("activation",jdbc.queryForMap("""
            WITH paid AS (SELECT payment_id,uid,paid_at FROM payment_callback_inbox
                WHERE event_type='payment.succeeded' AND paid_at>=:start AND paid_at<:end)
            SELECT count(*) AS payments,count(*) FILTER(WHERE EXISTS(
                SELECT 1 FROM product_events e WHERE e.payment_id=p.payment_id AND e.user_id=p.uid
                    AND e.event_type IN ('HINT_REVEALED','PRO_FEATURE_USED') AND e.is_pro
                    AND e.occurred_at>=p.paid_at AND e.occurred_at<:end)
                OR EXISTS(SELECT 1 FROM app_events a WHERE a.user_id=p.uid AND a.event_type='FLOW_PRO_TASK_ISSUED'
                    AND (a.created_at AT TIME ZONE :server_zone)>=p.paid_at AND (a.created_at AT TIME ZONE :server_zone)<:end
                    AND position(p.payment_id::text in coalesce(a.properties,''))>0)) AS used_pro
            FROM paid p
            """,p));
        result.put("hints",jdbc.queryForList("""
            SELECT hint_level AS level,count(*) AS reveals,count(DISTINCT user_id) AS users,
                count(DISTINCT task_id) AS tasks,count(*) FILTER(WHERE is_pro) AS pro_reveals
            FROM product_events WHERE event_type='HINT_REVEALED' AND occurred_at>=:start AND occurred_at<:end
            GROUP BY hint_level ORDER BY hint_level
            """,p));
        result.put("hint_followup",jdbc.queryForMap(PRACTICE+"""
            SELECT count(*) AS attempts_after_hint,count(*) FILTER(WHERE a.correct) AS correct_after_hint
            FROM practice a WHERE a.at>=:start AND a.at<:end AND EXISTS(
                SELECT 1 FROM product_events e WHERE e.event_type='HINT_REVEALED' AND e.user_id=a.user_id
                AND e.task_id=a.task_id AND e.occurred_at<=a.at AND e.occurred_at>a.at-interval '1 day')
            """,p));
        result.put("hint_coverage",jdbc.queryForList("""
            SELECT h.level,count(*) AS verified FROM task_hints h JOIN ege_tasks t ON t.id=h.task_id
            WHERE h.status='VERIFIED' AND h.task_hash=encode(sha256(convert_to(
                coalesce(t.formulation,'')||'|'||coalesce(t.question_html,'')||'|'||coalesce(t.answer,''),'UTF8')),'hex')
            GROUP BY h.level ORDER BY h.level
            """,p));
        result.put("ai",jdbc.queryForList("""
            SELECT provider,coalesce(actual_model,requested_model) AS model,currency,dry_run,
                count(*) AS calls,count(*) FILTER(WHERE status<>'SUCCESS') AS failed_calls,
                count(*) FILTER(WHERE attempt>1) AS retries,count(*) FILTER(WHERE estimated_cost IS NULL) AS unknown_cost_calls,
                sum(input_tokens) AS input_tokens,sum(output_tokens) AS output_tokens,
                sum(estimated_cost) AS known_cost,round(avg(duration_ms)) AS mean_duration_ms
            FROM ai_call_usage WHERE started_at>=:start AND started_at<:end
            GROUP BY provider,coalesce(actual_model,requested_model),currency,dry_run ORDER BY provider,model,dry_run
            """,p));
        result.put("ai_daily_cost",jdbc.queryForList("""
            SELECT to_char(started_at AT TIME ZONE :zone,'YYYY-MM-DD') AS day,currency,
                sum(estimated_cost) AS known_cost,count(*) FILTER(WHERE estimated_cost IS NULL) AS unknown_cost_calls
            FROM ai_call_usage WHERE started_at>=:start AND started_at<:end
            GROUP BY 1,currency ORDER BY 1,currency
            """,p));
        result.put("generation",jdbc.queryForList("""
            SELECT dry_run,outcome,count(*) AS tasks,sum(verified_levels) AS verified_levels,
                count(*) FILTER(WHERE verified_levels=3) AS complete_sets
            FROM ai_generation_results WHERE recorded_at>=:start AND recorded_at<:end
            GROUP BY dry_run,outcome ORDER BY dry_run,outcome
            """,p));
        result.put("ai_unit_cost",jdbc.queryForList("""
            SELECT a.currency,r.dry_run,sum(a.estimated_cost) AS known_cost,
                count(DISTINCT (r.run_id,r.task_id)) FILTER(WHERE r.verified_levels=3) AS complete_sets,
                count(*) FILTER(WHERE a.estimated_cost IS NULL) AS unknown_cost_calls,
                CASE WHEN count(*) FILTER(WHERE a.estimated_cost IS NULL)=0 AND NOT bool_or(EXISTS(
                    SELECT 1 FROM ai_call_usage missing WHERE missing.run_id=r.run_id AND missing.task_id=r.task_id
                    AND missing.estimated_cost IS NULL)) THEN
                    sum(a.estimated_cost)/nullif(count(DISTINCT (r.run_id,r.task_id)) FILTER(WHERE r.verified_levels=3),0)
                    ELSE NULL END AS cost_per_complete_set
            FROM ai_generation_results r LEFT JOIN ai_call_usage a ON a.run_id=r.run_id AND a.task_id=r.task_id
            WHERE r.recorded_at>=:start AND r.recorded_at<:end
            GROUP BY a.currency,r.dry_run ORDER BY a.currency,r.dry_run
            """,p));
        result.put("campaigns",jdbc.queryForList("""
            SELECT coalesce(campaign,'unattributed') AS campaign,
                count(DISTINCT user_id) FILTER(WHERE e.event_type='PRO_OFFER_VIEWED') AS offered,
                count(DISTINCT user_id) FILTER(WHERE e.event_type='PRO_OFFER_CLICKED') AS clicked,
                count(DISTINCT e.payment_id) FILTER(WHERE e.event_type='CHECKOUT_CREATED') AS checkouts,
                count(DISTINCT p.payment_id) AS paid
            FROM product_events e LEFT JOIN payment_callback_inbox p ON e.event_type='CHECKOUT_CREATED'
                AND p.payment_id=e.payment_id AND p.uid=e.user_id AND p.event_type='payment.succeeded' AND p.paid_at<:end
            WHERE e.occurred_at>=:start AND e.occurred_at<:end
            GROUP BY campaign ORDER BY offered DESC LIMIT 50
            """,p));
        result.put("limitations",List.of(
                "Воронка: уникальные пользователи, порядок показ → клик → платёж, окно 7 дней. Источники могут пересекаться.",
                "D7/D30: решение проверяемого задания ровно на 7-й/30-й день после первой практики; только завершённые дни.",
                "Клиентские показы могут теряться при закрытии страницы или блокировке запросов. Покупки подтверждаются сервером.",
                "Стоимость AI — оценка по настроенным расценкам, неизвестные вызовы не считаются бесплатными. Валюты не суммируются.",
                "Суммы платежей и возвраты отсутствуют в текущем контракте платёжного сервиса: выручка здесь не вычисляется.",
                "Правильный ответ после подсказки — наблюдение, не доказательство учебного эффекта."));
        return result;
    }
}
