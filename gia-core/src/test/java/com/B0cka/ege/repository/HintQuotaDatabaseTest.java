package com.B0cka.ege.repository;

import com.B0cka.ege.component.hint.AnonymousSubjectResolver;
import com.B0cka.ege.component.hint.HintSubjectHasher;
import com.B0cka.ege.config.HintLimitProperties;
import com.B0cka.ege.service.HintQuotaService;
import com.B0cka.ege.service.HintQuotaService.RevealOutcome;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Настоящая схема из Liquibase и настоящий PostgreSQL: атомарность списания, сутки, чистка. */
class HintQuotaDatabaseTest {

    private static final Instant NOW = Instant.parse("2026-09-27T10:00:00Z"); // 13:00 МСК
    private static final LocalDate DAY = LocalDate.of(2026, 9, 27);

    private static PostgreSQLContainer<?> postgres;
    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void migrate() throws Exception {
        postgres = new PostgreSQLContainer<>("postgres:16-alpine");
        postgres.start();
        dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        try (Connection connection = dataSource.getConnection()) {
            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));
            new Liquibase("db/changelog/db.changelog-master.yaml", new ClassLoaderResourceAccessor(), database)
                    .update("");
        }
        jdbc = new JdbcTemplate(dataSource);
        for (int id = 1; id <= 20; id++) {
            jdbc.update("INSERT INTO ege_tasks (id, subject, external_id) VALUES (?, 'math', ?)", id, "T" + id);
        }
    }

    @AfterAll
    static void stop() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE hint_usage_events, hint_quota_usage");
    }

    @Test
    void concurrentRevealsNeverExceedLimit() throws Exception {
        HintQuotaService service = service(NOW, limits());
        var guest = service.subject("guest-1", false, false, false);

        List<Callable<RevealOutcome>> reveals = new ArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        for (long task = 1; task <= 20; task++) {
            long taskId = task;
            reveals.add(() -> {
                start.await();
                return service.reveal(guest, DAY, taskId, 1);
            });
        }
        ExecutorService pool = Executors.newFixedThreadPool(20);
        try {
            List<Future<RevealOutcome>> futures = reveals.stream().map(pool::submit).toList();
            start.countDown();
            List<RevealOutcome> outcomes = new ArrayList<>();
            for (Future<RevealOutcome> future : futures) {
                outcomes.add(future.get());
            }
            Map<RevealOutcome, Long> counts = outcomes.stream()
                    .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
            assertThat(counts).containsEntry(RevealOutcome.CHARGED, 8L)
                    .containsEntry(RevealOutcome.LIMIT_REACHED, 12L);
        } finally {
            pool.shutdownNow();
        }

        assertThat(usedToday(guest.subjectHash())).isEqualTo(8);
        assertThat(events("REVEALED")).isEqualTo(8);
        assertThat(events("LIMIT_REACHED")).isEqualTo(1);
    }

    @Test
    void repeatViewIsFreeAndDenialLeavesNoTrace() {
        HintLimitProperties limits = limits();
        limits.setAnonymousDaily(1);
        HintQuotaService service = service(NOW, limits);
        var guest = service.subject("guest-1", false, false, false);

        assertThat(service.reveal(guest, DAY, 1, 1)).isEqualTo(RevealOutcome.CHARGED);
        assertThat(service.reveal(guest, DAY, 1, 1)).isEqualTo(RevealOutcome.ALREADY_REVEALED);
        assertThat(service.reveal(guest, DAY, 2, 1)).isEqualTo(RevealOutcome.LIMIT_REACHED);
        assertThat(service.reveal(guest, DAY, 3, 1)).isEqualTo(RevealOutcome.LIMIT_REACHED);

        assertThat(usedToday(guest.subjectHash())).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT task_id FROM hint_usage_events WHERE event = 'REVEALED'", Long.class))
                .containsExactly(1L);
        assertThat(events("LIMIT_REACHED")).isEqualTo(1);
        assertThat(service.revealedLevels(guest, DAY, 1)).containsExactly(1);
    }

    @Test
    void guestAndSameAccountAfterRegistrationCountSeparately() {
        HintQuotaService service = service(NOW, limits());
        var guest = service.subject("user-1", false, false, false);
        for (long task = 1; task <= 8; task++) {
            assertThat(service.reveal(guest, DAY, task, 1)).isEqualTo(RevealOutcome.CHARGED);
        }
        assertThat(service.reveal(guest, DAY, 9, 1)).isEqualTo(RevealOutcome.LIMIT_REACHED);

        var registered = service.subject("user-1", false, false, true);
        assertThat(service.reveal(registered, DAY, 9, 1)).isEqualTo(RevealOutcome.CHARGED);
        assertThat(service.status(registered, DAY).remaining()).isEqualTo(19);
        // для воронки: и гостевые, и новые записи несут один и тот же хэш аккаунта
        assertThat(jdbc.queryForList("SELECT DISTINCT account_hash FROM hint_usage_events", String.class))
                .containsExactly(registered.accountHash());
    }

    @Test
    void moscowMidnightResetsQuota() {
        HintLimitProperties limits = limits();
        limits.setAnonymousDaily(1);
        HintQuotaService evening = service(Instant.parse("2026-09-27T20:59:59Z"), limits);
        HintQuotaService afterMidnight = service(Instant.parse("2026-09-27T21:00:00Z"), limits);
        var guest = evening.subject("guest-1", false, false, false);

        assertThat(evening.reveal(guest, evening.today(), 1, 1)).isEqualTo(RevealOutcome.CHARGED);
        assertThat(evening.reveal(guest, evening.today(), 2, 1)).isEqualTo(RevealOutcome.LIMIT_REACHED);
        assertThat(afterMidnight.today()).isEqualTo(LocalDate.of(2026, 9, 28));
        assertThat(afterMidnight.reveal(guest, afterMidnight.today(), 2, 1)).isEqualTo(RevealOutcome.CHARGED);
    }

    @Test
    void dailyCleanupRemovesOldGuestDataOnly() {
        HintQuotaService service = service(NOW, limits());
        var guest = service.subject("guest-1", false, false, false);
        var registered = service.subject("user-2", false, false, true);
        insertEvent(guest, "ANONYMOUS", DAY.minusDays(31), 1);
        insertEvent(guest, "ANONYMOUS", DAY.minusDays(29), 2);
        insertEvent(registered, "REGISTERED", DAY.minusDays(31), 3);
        insertCounter(guest.subjectHash(), DAY.minusDays(2));
        insertCounter(guest.subjectHash(), DAY.minusDays(1));

        service.reveal(guest, DAY, 4, 1); // первое открытие суток запускает чистку

        assertThat(jdbc.queryForList("SELECT task_id FROM hint_usage_events ORDER BY task_id", Long.class))
                .containsExactly(2L, 3L, 4L);
        assertThat(jdbc.queryForList("SELECT usage_day FROM hint_quota_usage ORDER BY usage_day", LocalDate.class))
                .containsExactly(DAY.minusDays(1), DAY);
    }

    @Test
    void schemaRejectsMalformedEvents() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO hint_usage_events (usage_day, subject_hash, account_hash, tier, event, task_id, level)
                VALUES (?, repeat('a', 64), repeat('a', 64), 'ANONYMOUS', 'LIMIT_REACHED', 1, 1)
                """, DAY)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO hint_usage_events (usage_day, subject_hash, account_hash, tier, event, task_id, level)
                VALUES (?, repeat('a', 64), repeat('a', 64), 'ANONYMOUS', 'REVEALED', 1, 4)
                """, DAY)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO hint_quota_usage (subject_hash, usage_day, tier, used) VALUES (repeat('a', 64), ?, 'GOD', 1)
                """, DAY)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static HintLimitProperties limits() {
        HintLimitProperties limits = new HintLimitProperties();
        limits.setHashSecret("db-test-secret");
        return limits;
    }

    private static HintQuotaService service(Instant now, HintLimitProperties limits) {
        return new HintQuotaService(new HintQuotaRepository(new NamedParameterJdbcTemplate(dataSource)),
                new HintSubjectHasher(limits), limits,
                new DefaultListableBeanFactory().getBeanProvider(AnonymousSubjectResolver.class),
                new DataSourceTransactionManager(dataSource), Clock.fixed(now, ZoneOffset.UTC));
    }

    private static int usedToday(String subjectHash) {
        return jdbc.queryForObject("SELECT used FROM hint_quota_usage WHERE subject_hash = ? AND usage_day = ?",
                Integer.class, subjectHash, DAY);
    }

    private static long events(String event) {
        return jdbc.queryForObject("SELECT count(*) FROM hint_usage_events WHERE event = ?", Long.class, event);
    }

    private static void insertEvent(HintQuotaService.Subject subject, String tier, LocalDate day, long taskId) {
        jdbc.update("""
                INSERT INTO hint_usage_events (usage_day, subject_hash, account_hash, tier, event, task_id, level)
                VALUES (?, ?, ?, ?, 'REVEALED', ?, 1)
                """, day, subject.subjectHash(), subject.accountHash(), tier, taskId);
    }

    private static void insertCounter(String subjectHash, LocalDate day) {
        jdbc.update("INSERT INTO hint_quota_usage (subject_hash, usage_day, tier, used) VALUES (?, ?, 'ANONYMOUS', 1)",
                subjectHash, day);
    }
}
