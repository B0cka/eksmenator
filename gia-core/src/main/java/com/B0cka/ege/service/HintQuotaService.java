package com.B0cka.ege.service;

import com.B0cka.ege.component.hint.AnonymousSubjectResolver;
import com.B0cka.ege.component.hint.HintSubjectHasher;
import com.B0cka.ege.config.HintLimitProperties;
import com.B0cka.ege.dto.response.HintQuotaDto;
import com.B0cka.ege.enums.HintQuotaTier;
import com.B0cka.ege.repository.HintQuotaRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Суточная квота открытий подсказок поверх пейволла. Отказ (лимит) откатывает транзакцию —
 * ничего не списано; упор в лимит пишется в журнал отдельно, как факт для воронки.
 */
@Slf4j
@Service
public class HintQuotaService {

    private static final int MAX_ANONYMOUS_KEY_LENGTH = 512;
    private static final AnonymousSubjectResolver GUEST_ACCOUNT = (request, guestUserId) -> Optional.empty();

    private final HintQuotaRepository repository;
    private final HintSubjectHasher hasher;
    private final HintLimitProperties properties;
    private final ObjectProvider<AnonymousSubjectResolver> anonymousResolver;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final AtomicReference<LocalDate> lastCleanup = new AtomicReference<>();

    public HintQuotaService(HintQuotaRepository repository,
                            HintSubjectHasher hasher,
                            HintLimitProperties properties,
                            ObjectProvider<AnonymousSubjectResolver> anonymousResolver,
                            PlatformTransactionManager transactionManager,
                            Clock flowClock) {
        this.repository = repository;
        this.hasher = hasher;
        this.properties = properties;
        this.anonymousResolver = anonymousResolver;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = flowClock;
    }

    /** Чей счётчик и какой лимит. subjectHash/accountHash — null для UNLIMITED. */
    public record Subject(HintQuotaTier tier, String subjectHash, String accountHash, Integer limit) {
        public boolean unlimited() {
            return tier == HintQuotaTier.UNLIMITED;
        }
    }

    public enum RevealOutcome {
        /** Списано одно открытие. */
        CHARGED,
        /** Уже открывал сегодня — бесплатно. */
        ALREADY_REVEALED,
        /** Лимит исчерпан — ничего не списано. */
        LIMIT_REACHED
    }

    public Subject subject(String userId, boolean godMode, boolean pro, boolean registered) {
        if (godMode || !properties.isEnabled()) {
            return new Subject(HintQuotaTier.UNLIMITED, null, null, null);
        }
        String account = hasher.account(userId);
        if (pro) {
            return new Subject(HintQuotaTier.PRO, account, account, properties.getProDaily());
        }
        if (registered) {
            return new Subject(HintQuotaTier.REGISTERED, account, account, properties.getRegisteredDaily());
        }
        return new Subject(HintQuotaTier.ANONYMOUS, hasher.anonymous(anonymousKey(userId)), account,
                properties.getAnonymousDaily());
    }

    /** Сутки по hints.limits.zone. */
    public LocalDate today() {
        return clock.instant().atZone(properties.getZone()).toLocalDate();
    }

    public HintQuotaDto status(Subject subject, LocalDate day) {
        if (subject.unlimited()) {
            return new HintQuotaDto(HintQuotaTier.UNLIMITED, null, 0, null, null);
        }
        int used = repository.used(subject.subjectHash(), day);
        String resetsAt = day.plusDays(1).atStartOfDay(properties.getZone())
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        return new HintQuotaDto(subject.tier(), subject.limit(), used,
                Math.max(0, subject.limit() - used), resetsAt);
    }

    public Set<Integer> revealedLevels(Subject subject, LocalDate day, long taskId) {
        return subject.unlimited() ? Set.of() : repository.revealedLevels(subject.subjectHash(), day, taskId);
    }

    /** Вызывать только после проверки пейволла: блокировки уровня сюда не доходят. */
    public RevealOutcome reveal(Subject subject, LocalDate day, long taskId, int level) {
        if (subject.unlimited()) {
            return RevealOutcome.ALREADY_REVEALED;
        }
        cleanupIfDue(day);

        RevealOutcome outcome = transaction.execute(status -> {
            if (!repository.insertReveal(subject.subjectHash(), subject.accountHash(), subject.tier(),
                    day, taskId, level)) {
                return RevealOutcome.ALREADY_REVEALED;
            }
            if (repository.charge(subject.subjectHash(), subject.tier(), day, subject.limit()).isEmpty()) {
                status.setRollbackOnly();
                return RevealOutcome.LIMIT_REACHED;
            }
            return RevealOutcome.CHARGED;
        });

        if (outcome == RevealOutcome.LIMIT_REACHED) {
            try {
                repository.recordLimitReached(subject.subjectHash(), subject.accountHash(), subject.tier(), day);
            } catch (RuntimeException e) {
                log.warn("Не удалось записать упор в лимит подсказок: {}", e.getClass().getSimpleName());
            }
        }
        return outcome;
    }

    private String anonymousKey(String guestUserId) {
        try {
            Optional<String> key = anonymousResolver.getIfUnique(() -> GUEST_ACCOUNT)
                    .resolve(currentRequest(), guestUserId);
            if (key != null && key.isPresent() && !key.get().isBlank()
                    && key.get().length() <= MAX_ANONYMOUS_KEY_LENGTH) {
                return key.get();
            }
        } catch (RuntimeException e) {
            log.warn("AnonymousSubjectResolver упал ({}), ключ квоты — гостевой аккаунт",
                    e.getClass().getSimpleName());
        }
        return guestUserId;
    }

    private static HttpServletRequest currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest()
                : null;
    }

    /** Раз в сутки на инстанс, при первом открытии: без @EnableScheduling и его побочных эффектов. */
    private void cleanupIfDue(LocalDate day) {
        LocalDate previous = lastCleanup.get();
        if (day.equals(previous) || !lastCleanup.compareAndSet(previous, day)) {
            return;
        }
        try {
            int removed = repository.cleanup(day.minusDays(properties.getAnonymousRetentionDays()), day.minusDays(1));
            if (removed > 0) {
                log.info("Лимиты подсказок: удалено старых записей {}", removed);
            }
        } catch (RuntimeException e) {
            log.warn("Чистка лимитов подсказок не удалась: {}", e.getClass().getSimpleName());
        }
    }
}
