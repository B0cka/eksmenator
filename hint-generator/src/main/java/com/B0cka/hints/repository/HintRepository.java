package com.B0cka.hints.repository;

import com.B0cka.hints.config.HintRunProperties;
import com.B0cka.hints.model.GeneratedHint;
import com.B0cka.hints.model.GenerationOutcome;
import com.B0cka.hints.model.TaskForHints;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
@RequiredArgsConstructor
public class HintRepository {

    static final String TASK_HASH_SQL = """
            encode(sha256(convert_to(
                coalesce(t.formulation, '') || '|' || coalesce(t.question_html, '') || '|' || coalesce(t.answer, ''),
                'UTF8')), 'hex')""";

    private static final String FIND_CANDIDATES = """
            WITH attempts AS (
                SELECT st.task_id, st.user_id, st.correct
                FROM solved_tasks st
                WHERE st.myself = true AND st.correct IS NOT NULL
                UNION ALL
                -- у старых variant_answers task_id бывает NULL — достаём по external_id
                SELECT COALESCE(va.task_id, et.id), vs.user_id, va.correct
                FROM variant_answers va
                JOIN variant_submissions vs ON vs.id = va.submission_id
                LEFT JOIN ege_tasks et ON va.task_id IS NULL AND et.external_id = va.external_id
                WHERE va.correct IS NOT NULL
            ),
            task_stats AS (
                SELECT task_id,
                       COUNT(DISTINCT user_id) AS users,
                       AVG(CASE WHEN correct THEN 1.0 ELSE 0.0 END) AS accuracy
                FROM attempts
                WHERE task_id IS NOT NULL
                GROUP BY task_id
            ),
            type_stats AS (
                SELECT t.task_type, AVG(CASE WHEN a.correct THEN 1.0 ELSE 0.0 END) AS accuracy
                FROM attempts a
                JOIN ege_tasks t ON t.id = a.task_id
                WHERE t.subject = :subject
                GROUP BY t.task_type
            ),
            candidates AS (
                SELECT t.id, t.external_id, t.subject, t.task_type, t.formulation, t.question_html, t.answer,
                       %s AS task_hash,
                       COALESCE(ts.users * (1 - ts.accuracy), 0) AS stuck_users,
                       COALESCE(1 - ty.accuracy, 0) AS type_error_rate
                FROM ege_tasks t
                LEFT JOIN task_stats ts ON ts.task_id = t.id
                LEFT JOIN type_stats ty ON ty.task_type = t.task_type
                WHERE t.subject = :subject
                  AND t.answer IS NOT NULL AND btrim(t.answer) <> ''
                  AND (t.answer_type IS NULL OR t.answer_type NOT IN ('OPEN_ANSWER', 'UNKNOWN'))
                  AND (:allTypes OR t.task_type IN (:taskTypes))
                  AND (NOT :skipFigures OR NOT EXISTS (
                      SELECT 1 FROM task_images i WHERE i.task_id = t.id AND i.kind = 'FIGURE'))
            )
            SELECT c.*
            FROM candidates c
            WHERE :regenerate OR NOT EXISTS (
                SELECT 1 FROM hint_generation_log l
                WHERE l.task_id = c.id AND l.task_hash = c.task_hash AND l.outcome <> 'ERROR')
            ORDER BY c.stuck_users DESC, c.type_error_rate DESC, c.id
            LIMIT :limit
            """.formatted(TASK_HASH_SQL);

    private static final String UPSERT_HINT = """
            INSERT INTO task_hints (task_id, level, body, status, critic_note, task_hash,
                                    solver_model, critic_model, prompt_version)
            VALUES (:taskId, :level, :body, :status, :criticNote, :taskHash,
                    :solverModel, :criticModel, :promptVersion)
            ON CONFLICT (task_id, level) DO UPDATE SET
                body = EXCLUDED.body,
                status = EXCLUDED.status,
                critic_note = EXCLUDED.critic_note,
                task_hash = EXCLUDED.task_hash,
                solver_model = EXCLUDED.solver_model,
                critic_model = EXCLUDED.critic_model,
                prompt_version = EXCLUDED.prompt_version,
                updated_at = now()
            WHERE :regenerate OR NOT (task_hints.status = 'VERIFIED' AND task_hints.task_hash = EXCLUDED.task_hash)
            """;

    private static final String FLAG_STALE_HINTS = """
            UPDATE task_hints
            SET status = 'FLAGGED',
                critic_note = 'Задание изменилось после генерации, подсказка устарела',
                updated_at = now()
            WHERE task_id = :taskId AND task_hash <> :taskHash AND status <> 'FLAGGED'
            """;

    private static final String INSERT_LOG = """
            INSERT INTO hint_generation_log (task_id, task_hash, outcome, model_answer, solution_text, solver_model)
            VALUES (:taskId, :taskHash, :outcome, :modelAnswer, :solutionText, :solverModel)
            """;

    private static final int MODEL_ANSWER_MAX = 255;

    private final NamedParameterJdbcTemplate jdbc;

    public List<TaskForHints> findCandidates(HintRunProperties run) {
        boolean allTypes = run.getTaskTypes() == null || run.getTaskTypes().isEmpty();
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("subject", run.getSubject())
                .addValue("allTypes", allTypes)
                // IN () с пустым списком — синтаксическая ошибка, при allTypes список не используется
                .addValue("taskTypes", allTypes ? List.of("") : run.getTaskTypes())
                .addValue("skipFigures", run.isSkipFigures())
                .addValue("limit", run.getLimit())
                .addValue("regenerate", run.isRegenerate());

        return jdbc.query(FIND_CANDIDATES, params, (rs, i) -> new TaskForHints(
                rs.getLong("id"),
                rs.getString("external_id"),
                rs.getString("subject"),
                rs.getString("task_type"),
                rs.getString("formulation"),
                rs.getString("question_html"),
                rs.getString("answer"),
                rs.getString("task_hash")));
    }
    public void saveHints(TaskForHints task, List<GeneratedHint> hints, String solverModel, String promptVersion,
                          boolean regenerate) {
        SqlParameterSource[] batch = hints.stream()
                .map(h -> new MapSqlParameterSource()
                        .addValue("taskId", task.id())
                        .addValue("level", h.level())
                        .addValue("body", h.body())
                        .addValue("status", h.status().name())
                        .addValue("criticNote", h.criticNote())
                        .addValue("taskHash", task.taskHash())
                        .addValue("solverModel", solverModel)
                        .addValue("criticModel", h.criticModel())
                        .addValue("promptVersion", promptVersion)
                        .addValue("regenerate", regenerate))
                .toArray(SqlParameterSource[]::new);
        jdbc.batchUpdate(UPSERT_HINT, batch);
    }

    public int flagStaleHints(TaskForHints task) {
        return jdbc.update(FLAG_STALE_HINTS, new MapSqlParameterSource()
                .addValue("taskId", task.id())
                .addValue("taskHash", task.taskHash()));
    }

    public void log(TaskForHints task, GenerationOutcome outcome, String modelAnswer,
                    String solutionText, String solverModel) {
        jdbc.update(INSERT_LOG, new MapSqlParameterSource()
                .addValue("taskId", task.id())
                .addValue("taskHash", task.taskHash())
                .addValue("outcome", outcome.name())
                .addValue("modelAnswer", truncate(modelAnswer, MODEL_ANSWER_MAX))
                .addValue("solutionText", solutionText)
                .addValue("solverModel", solverModel));
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
