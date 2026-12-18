package com.B0cka.ege.repository;

import com.B0cka.ege.enums.HintQuotaTier;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * hint_quota_usage — счётчик открытий субъекта за сутки (для проверки лимита);
 * hint_usage_events — журнал: одно REVEALED на субъект/сутки/задание/уровень, одно LIMIT_REACHED на субъект/сутки.
 * Все идентификаторы — HMAC из HintSubjectHasher.
 */
@Repository
@RequiredArgsConstructor
public class HintQuotaRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public int used(String subjectHash, LocalDate day) {
        List<Integer> rows = jdbc.queryForList("""
                SELECT used FROM hint_quota_usage WHERE subject_hash = :subject AND usage_day = :day
                """, params(subjectHash, day), Integer.class);
        return rows.isEmpty() ? 0 : rows.getFirst();
    }

    public Set<Integer> revealedLevels(String subjectHash, LocalDate day, long taskId) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT level FROM hint_usage_events
                WHERE subject_hash = :subject AND usage_day = :day AND task_id = :task AND event = 'REVEALED'
                """, params(subjectHash, day).addValue("task", taskId), Integer.class));
    }

    /** @return false — этот уровень субъект уже открывал сегодня (повторный просмотр) */
    public boolean insertReveal(String subjectHash, String accountHash, HintQuotaTier tier,
                                LocalDate day, long taskId, int level) {
        return jdbc.update("""
                INSERT INTO hint_usage_events (usage_day, subject_hash, account_hash, tier, event, task_id, level)
                VALUES (:day, :subject, :account, :tier, 'REVEALED', :task, :level)
                ON CONFLICT (subject_hash, usage_day, task_id, level) WHERE event = 'REVEALED' DO NOTHING
                """, params(subjectHash, day).addValue("account", accountHash).addValue("tier", tier.name())
                .addValue("task", taskId).addValue("level", level)) == 1;
    }

    /**
     * Списывает одно открытие, если used < limit. Строка счётчика блокируется до конца транзакции,
     * поэтому параллельные открытия не превысят лимит.
     *
     * @return новое значение used или пусто, если лимит исчерпан
     */
    public Optional<Integer> charge(String subjectHash, HintQuotaTier tier, LocalDate day, int limit) {
        if (limit <= 0) {
            return Optional.empty();
        }
        List<Integer> used = jdbc.queryForList("""
                INSERT INTO hint_quota_usage (subject_hash, usage_day, tier, used)
                VALUES (:subject, :day, :tier, 1)
                ON CONFLICT (subject_hash, usage_day) DO UPDATE
                    SET used = hint_quota_usage.used + 1, tier = EXCLUDED.tier, updated_at = now()
                    WHERE hint_quota_usage.used < :limit
                RETURNING used
                """, params(subjectHash, day).addValue("tier", tier.name()).addValue("limit", limit), Integer.class);
        return used.stream().findFirst();
    }

    /** Упор в лимит для воронки — не больше одной записи на субъект в сутки. */
    public void recordLimitReached(String subjectHash, String accountHash, HintQuotaTier tier, LocalDate day) {
        jdbc.update("""
                INSERT INTO hint_usage_events (usage_day, subject_hash, account_hash, tier, event)
                VALUES (:day, :subject, :account, :tier, 'LIMIT_REACHED')
                ON CONFLICT (subject_hash, usage_day) WHERE event = 'LIMIT_REACHED' DO NOTHING
                """, params(subjectHash, day).addValue("account", accountHash).addValue("tier", tier.name()));
    }

    /**
     * Записи гостей старше anonymousCutoff и счётчики старше counterCutoff.
     * Журнал зарегистрированных и Pro остаётся для воронки.
     */
    public int cleanup(LocalDate anonymousCutoff, LocalDate counterCutoff) {
        int events = jdbc.update("""
                DELETE FROM hint_usage_events WHERE tier = 'ANONYMOUS' AND usage_day < :cutoff
                """, new MapSqlParameterSource("cutoff", Date.valueOf(anonymousCutoff)));
        int counters = jdbc.update("""
                DELETE FROM hint_quota_usage WHERE usage_day < :cutoff
                """, new MapSqlParameterSource("cutoff", Date.valueOf(counterCutoff)));
        return events + counters;
    }

    private static MapSqlParameterSource params(String subjectHash, LocalDate day) {
        return new MapSqlParameterSource("subject", subjectHash).addValue("day", Date.valueOf(day));
    }
}
