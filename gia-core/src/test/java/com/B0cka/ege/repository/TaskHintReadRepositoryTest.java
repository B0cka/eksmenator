package com.B0cka.ege.repository;

import com.B0cka.ege.entity.ImageEntity;
import com.B0cka.ege.entity.TaskEntity;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.testcontainers.containers.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercises the real Spring Data native queries and projections against PostgreSQL. */
class TaskHintReadRepositoryTest {
    private static PostgreSQLContainer<?> postgres;
    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static LocalContainerEntityManagerFactoryBean factory;
    private static EntityManager entityManager;
    private static TaskHintReadRepository repository;
    private static String schema;

    @BeforeAll
    static void connect() {
        String url = System.getProperty("hint.test.jdbc-url");
        String user = System.getProperty("hint.test.jdbc-user", "postgres");
        String password = System.getProperty("hint.test.jdbc-password", "postgres");
        if (url == null) {
            postgres = new PostgreSQLContainer<>("postgres:16-alpine");
            postgres.start();
            url = postgres.getJdbcUrl();
            user = postgres.getUsername();
            password = postgres.getPassword();
        }
        dataSource = new DriverManagerDataSource(url, user, password);
        schema = "hint_test_" + UUID.randomUUID().toString().replace("-", "");
        new JdbcTemplate(dataSource).execute("CREATE SCHEMA " + schema);
        dataSource.setUrl(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema);
        jdbc = new JdbcTemplate(dataSource);
        // Only columns used by these read queries are required; production migrations stay unchanged.
        jdbc.execute("""
                CREATE TABLE ege_tasks (
                    id bigint PRIMARY KEY, external_id varchar(255) UNIQUE, grade bigint,
                    subject varchar(255), formulation text, question_html text, answer text);
                CREATE TABLE task_hints (
                    id bigserial PRIMARY KEY, task_id bigint REFERENCES ege_tasks(id),
                    level integer, body text NOT NULL, status varchar(16), task_hash varchar(64),
                    UNIQUE(task_id, level));
                CREATE TABLE solved_tasks (
                    id bigserial PRIMARY KEY, user_id varchar(255), task_id bigint,
                    myself boolean, correct boolean);
                CREATE INDEX idx_solved_user_task ON solved_tasks(user_id, task_id);
                CREATE TABLE variant_submissions (
                    id bigint PRIMARY KEY, user_id varchar(255), submitted_at timestamp);
                CREATE INDEX idx_variant_submissions_user_time
                    ON variant_submissions(user_id, submitted_at);
                CREATE TABLE variant_answers (
                    id bigserial PRIMARY KEY, submission_id bigint, task_id bigint,
                    external_id varchar(255), correct boolean);
                CREATE INDEX idx_variant_answers_submission ON variant_answers(submission_id);
                """);

        factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(dataSource);
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setManagedTypes(PersistenceManagedTypes.of(
                TaskEntity.class.getName(), ImageEntity.class.getName()));
        factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "none"));
        factory.afterPropertiesSet();
        entityManager = factory.getObject().createEntityManager();
        repository = new JpaRepositoryFactory(entityManager).getRepository(TaskHintReadRepository.class);
    }

    @AfterAll
    static void disconnect() {
        if (entityManager != null) entityManager.close();
        if (factory != null) factory.destroy();
        if (dataSource != null && schema != null) {
            new JdbcTemplate(dataSource).execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
        if (postgres != null) postgres.stop();
    }

    @BeforeEach
    void fixture() throws Exception {
        jdbc.execute("TRUNCATE task_hints, solved_tasks, variant_answers, variant_submissions, ege_tasks CASCADE");
        jdbc.update("""
                INSERT INTO ege_tasks(id, external_id, grade, subject, formulation, question_html, answer)
                VALUES (42, 'A33A46', 11, 'rus', ?, ?, ?), (43, 'OTHER', 9, 'math', '', '', '')
                """, " Текст|ё 😀\n", "<p>x&nbsp;y</p>", " 12 ");
        String hash = hash(" Текст|ё 😀\n|<p>x&nbsp;y</p>| 12 ");
        for (int level = 1; level <= 3; level++) {
            jdbc.update("""
                    INSERT INTO task_hints(task_id, level, body, status, task_hash)
                    VALUES (42, ?, ?, 'VERIFIED', ?)
                    """, level, "body-" + level, hash);
        }
    }

    @Test
    void readsVerifiedHintsWithExactUtf8HashIncludingWhitespaceHtmlAndDelimiters() {
        var rows = repository.findCurrentHints(42L, "A33A46", 11L, "rus");
        assertThat(rows).extracting(TaskHintReadRepository.HintRow::getLevel).containsExactly(1, 2, 3);
        assertThat(rows).extracting(TaskHintReadRepository.HintRow::getBody)
                .containsExactly("body-1", "body-2", "body-3");
    }

    @Test
    void nullFieldsHashAsEmptyStrings() throws Exception {
        jdbc.update("UPDATE ege_tasks SET formulation = NULL, question_html = NULL, answer = NULL WHERE id = 42");
        jdbc.update("UPDATE task_hints SET task_hash = ?", hash("||"));
        assertThat(repository.findCurrentHints(42L, "A33A46", 11L, "rus"))
                .extracting(TaskHintReadRepository.HintRow::getLevel).containsExactly(1, 2, 3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"formulation", "question_html", "answer"})
    void changingAnyHashedFieldMakesAllHintsUnavailable(String column) {
        jdbc.update("UPDATE ege_tasks SET " + column + " = 'changed' WHERE id = 42");
        assertTaskWithoutHints();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "FLAGGED"})
    void unverifiedHintsDoNotExposeBodies(String status) {
        jdbc.update("UPDATE task_hints SET status = ?", status);
        assertTaskWithoutHints();
    }

    @Test
    void onlyCurrentVerifiedLevelsRemain() {
        jdbc.update("UPDATE task_hints SET status = 'PENDING' WHERE level = 2");
        jdbc.update("UPDATE task_hints SET task_hash = repeat('0', 64) WHERE level = 3");
        assertThat(repository.findCurrentHints(42L, "A33A46", 11L, "rus"))
                .extracting(TaskHintReadRepository.HintRow::getLevel).containsExactly(1);
    }

    @Test
    void noHintsIsDifferentFromMissingTaskOrWrongScope() {
        jdbc.update("DELETE FROM task_hints");
        assertTaskWithoutHints();
        assertThat(repository.findCurrentHints(999L, "A33A46", 11L, "rus")).isEmpty();
        assertThat(repository.findCurrentHints(42L, "A33A46", 9L, "rus")).isEmpty();
        assertThat(repository.findCurrentHints(42L, "A33A46", 11L, "math")).isEmpty();
        assertThat(repository.findCurrentHints(42L, "OTHER", 11L, "rus")).isEmpty();
    }

    @Test
    void issuedUngradedOtherUserAndOtherTaskRowsDoNotCount() {
        jdbc.update("""
                INSERT INTO solved_tasks(user_id, task_id, myself, correct) VALUES
                    ('user-1', 42, false, true), ('user-1', 42, true, NULL),
                    ('other-user', 42, true, true), ('user-1', 43, true, true)
                """);
        assertThat(answered()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void eitherCorrectOrIncorrectSelfAnswerCounts(boolean correct) {
        jdbc.update("INSERT INTO solved_tasks(user_id, task_id, myself, correct) VALUES ('user-1', 42, true, ?)",
                correct);
        assertThat(answered()).isTrue();
    }

    @Test
    void variantAnswerCountsEvenWithoutCorrectnessAndLegacyTaskId() {
        jdbc.update("INSERT INTO variant_submissions(id, user_id) VALUES (1, 'user-1')");
        jdbc.update("""
                INSERT INTO variant_answers(submission_id, task_id, external_id, correct)
                VALUES (1, 42, 'A33A46', NULL)
                """);
        assertThat(answered()).isTrue();
        jdbc.update("UPDATE variant_answers SET task_id = NULL");
        assertThat(answered()).isTrue();
    }

    @Test
    void submissionsAloneOrAnswersForOtherUsersOrTasksDoNotCount() {
        jdbc.update("INSERT INTO variant_submissions(id, user_id) VALUES (1, 'user-1'), (2, 'other-user')");
        assertThat(answered()).isFalse();
        jdbc.update("""
                INSERT INTO variant_answers(submission_id, task_id, external_id, correct) VALUES
                    (2, 42, 'A33A46', true), (1, 43, 'OTHER', true), (1, NULL, 'OTHER', true),
                    (1, 43, 'A33A46', true)
                """);
        // A known internal ID takes precedence over external_id on inconsistent historical rows.
        assertThat(answered()).isFalse();
    }

    private boolean answered() {
        return repository.hasAnswered("user-1", 42L, "A33A46");
    }

    private void assertTaskWithoutHints() {
        var rows = repository.findCurrentHints(42L, "A33A46", 11L, "rus");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getLevel()).isNull();
        assertThat(rows.get(0).getBody()).isNull();
    }

    private static String hash(String input) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(input.getBytes(StandardCharsets.UTF_8)));
    }
}
