package com.B0cka.ege.repository;

import com.B0cka.ege.entity.TaskEntity;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface TaskHintReadRepository extends Repository<TaskEntity, Long> {

    // Literal copy of hint-generator's HintRepository.TASK_HASH_SQL. Keep both in sync.
    String TASK_HASH_SQL = """
            encode(sha256(convert_to(
                coalesce(t.formulation, '') || '|' || coalesce(t.question_html, '') || '|' || coalesce(t.answer, ''),
                'UTF8')), 'hex')""";

    // A null-level row means the task exists without current VERIFIED hints; no rows means 404.
    @Query(value = """
            SELECT h.level AS level, h.body AS body
            FROM ege_tasks t
            LEFT JOIN task_hints h ON h.task_id = t.id
                AND h.status = 'VERIFIED'
                AND h.task_hash =
            """ + TASK_HASH_SQL + """

            WHERE t.id = :taskId AND t.external_id = :externalId
                AND t.grade = :grade AND t.subject = :subject
            ORDER BY h.level
            """, nativeQuery = true)
    List<HintRow> findCurrentHints(@Param("taskId") Long taskId,
                                   @Param("externalId") String externalId,
                                   @Param("grade") Long grade,
                                   @Param("subject") String subject);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM solved_tasks st
                WHERE st.user_id = :userId AND st.task_id = :taskId
                    AND st.myself = true AND st.correct IS NOT NULL
            ) OR EXISTS (
                SELECT 1 FROM variant_submissions vs
                JOIN variant_answers va ON va.submission_id = vs.id
                WHERE vs.user_id = :userId
                    AND (va.task_id = :taskId
                        OR (va.task_id IS NULL AND va.external_id = :externalId))
            )
            """, nativeQuery = true)
    boolean hasAnswered(@Param("userId") String userId,
                        @Param("taskId") Long taskId,
                        @Param("externalId") String externalId);

    interface HintRow {
        Integer getLevel();
        String getBody();
    }
}
