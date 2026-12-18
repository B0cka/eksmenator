package com.B0cka.ege.service;

import com.B0cka.ege.component.cache.TaskExternalIdCache;
import com.B0cka.ege.config.HintProperties;
import com.B0cka.ege.dto.response.HintQuotaDto;
import com.B0cka.ege.dto.response.TaskHintDto;
import com.B0cka.ege.dto.response.TaskHintsResponse;
import com.B0cka.ege.enums.HintLockReason;
import com.B0cka.ege.ex.NotFoundException;
import com.B0cka.ege.repository.EntitlementRepository;
import com.B0cka.ege.repository.TaskHintReadRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class TaskHintService {

    private final TaskExternalIdCache taskExternalIdCache;
    private final TaskHintReadRepository hintRepository;
    private final EntitlementRepository entitlementRepository;
    private final HintProperties hintProperties;
    private final Clock flowClock;
    private final HintQuotaService quotaService;

    /** Итог открытия: body при успехе, reason при отказе (отказ ничего не списывает). */
    public record RevealResult(String taskId, int level, String body, boolean charged,
                               HintLockReason reason, HintQuotaDto quota) {
        public boolean revealed() {
            return reason == null;
        }
    }

    /** Просмотр: ничего не списывает. Тело — только у уровней, открытых сегодня (или без лимита). */
    @Transactional(readOnly = true)
    public TaskHintsResponse getHints(Long grade, String externalId, String subject) {
        Long taskId = requireTask(grade, externalId, subject);
        Map<Integer, String> bodies = currentBodies(taskId, externalId, grade, subject);
        Access access = access(taskId, externalId);

        LocalDate day = quotaService.today();
        Set<Integer> revealedToday = quotaService.revealedLevels(access.quota(), day, taskId);
        HintQuotaDto quota = quotaService.status(access.quota(), day);
        boolean exhausted = quota.remaining() != null && quota.remaining() == 0;

        List<TaskHintDto> hints = new ArrayList<>(3);
        for (int level = 1; level <= 3; level++) {
            boolean available = bodies.containsKey(level);
            HintLockReason lockReason = paywallLock(access, level);
            boolean revealed = available && lockReason == null
                    && (access.quota().unlimited() || revealedToday.contains(level));
            if (lockReason == null && available && !revealed && exhausted) {
                lockReason = HintLockReason.DAILY_LIMIT;
            }
            hints.add(new TaskHintDto(level, available, revealed, lockReason != null, lockReason,
                    revealed ? bodies.get(level) : null));
        }
        return new TaskHintsResponse(externalId, access.pro(), quota, List.copyOf(hints));
    }

    /**
     * Открытие уровня: списывает одно открытие, если сегодня этот уровень ещё не открывался.
     * Сначала пейволл (ответ, Pro), затем лимит — отказ по любой причине ничего не списывает.
     */
    public RevealResult reveal(Long grade, String externalId, String subject, int level) {
        Long taskId = requireTask(grade, externalId, subject);
        String body = currentBodies(taskId, externalId, grade, subject).get(level);
        if (body == null) {
            throw new NotFoundException("Подсказки этого уровня нет");
        }
        Access access = access(taskId, externalId);
        LocalDate day = quotaService.today();

        HintLockReason paywall = paywallLock(access, level);
        if (paywall != null) {
            return new RevealResult(externalId, level, null, false, paywall,
                    quotaService.status(access.quota(), day));
        }

        HintQuotaService.RevealOutcome outcome = quotaService.reveal(access.quota(), day, taskId, level);
        HintQuotaDto quota = quotaService.status(access.quota(), day);
        if (outcome == HintQuotaService.RevealOutcome.LIMIT_REACHED) {
            return new RevealResult(externalId, level, null, false, HintLockReason.DAILY_LIMIT, quota);
        }
        return new RevealResult(externalId, level, body,
                outcome == HintQuotaService.RevealOutcome.CHARGED, null, quota);
    }

    private Long requireTask(Long grade, String externalId, String subject) {
        Long taskId = taskExternalIdCache.getTaskId(grade, subject, externalId);
        if (taskId == null) {
            throw new NotFoundException("Такого задания нет");
        }
        return taskId;
    }

    private Map<Integer, String> currentBodies(Long taskId, String externalId, Long grade, String subject) {
        var rows = hintRepository.findCurrentHints(taskId, externalId, grade, subject);
        if (rows.isEmpty()) {
            // Recheck the database: a cached ID can outlive a deleted or changed task.
            throw new NotFoundException("Такого задания нет");
        }
        Map<Integer, String> bodies = new HashMap<>();
        for (var row : rows) {
            if (row.getLevel() != null) {
                bodies.put(row.getLevel(), row.getBody());
            }
        }
        return bodies;
    }

    private record Access(boolean godMode, boolean pro, boolean answered, HintQuotaService.Subject quota) {}

    private Access access(Long taskId, String externalId) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        String userId = (String) authentication.getPrincipal();
        Set<String> roles = new HashSet<>();
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            roles.add(authority.getAuthority());
        }
        boolean godMode = roles.contains("ROLE_GOD_MODE");

        Instant now = flowClock.instant();
        boolean pro = entitlementRepository.findByUserExternalId(userId)
                .filter(e -> e.getExpiresAt() != null && e.getExpiresAt().isAfter(now))
                .isPresent();
        boolean answered = !godMode && hintRepository.hasAnswered(userId, taskId, externalId);
        var quota = quotaService.subject(userId, godMode, pro, roles.contains("ROLE_CONUSER"));
        return new Access(godMode, pro, answered, quota);
    }

    /** Существующий пейволл: после ответа закрыто всё, уровни выше бесплатного — только Pro. */
    private HintLockReason paywallLock(Access access, int level) {
        if (access.godMode()) {
            return null;
        }
        if (access.answered()) {
            return HintLockReason.ALREADY_ANSWERED;
        }
        if (!access.pro() && level > hintProperties.getFreeMaxLevel()) {
            return HintLockReason.PRO_REQUIRED;
        }
        return null;
    }
}
