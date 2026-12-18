package com.B0cka.ege.service.impl;

import com.B0cka.common.dto.FipiAnswerType;
import com.B0cka.ege.aspect.TrackEvent;
import com.B0cka.ege.component.cache.TaskIdCache;
import com.B0cka.ege.component.cache.UserProgressCache;
import com.B0cka.ege.component.mapper.TaskDtoMapper;
import com.B0cka.ege.config.FlowProperties;
import com.B0cka.ege.dto.response.TaskDto;
import com.B0cka.ege.entity.SolvedTaskEntity;
import com.B0cka.ege.entity.TaskEntity;
import com.B0cka.ege.enums.AppEventType;
import com.B0cka.ege.enums.TaskMode;
import com.B0cka.ege.ex.NotFoundException;
import com.B0cka.ege.repository.*;
import com.B0cka.ege.service.StatsService;
import com.B0cka.ege.service.TaskService;
import com.B0cka.ege.service.flow.FlowNextResult;
import com.B0cka.ege.service.flow.FlowPolicy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class TaskServiceImpl implements TaskService {

    private final TaskRepository taskRepository;
    private final UserProgressCache userCache;
    private final UserRepository userRepository;
    private final TaskIdCache taskIdCache;
    private final TaskHistoryService taskHistoryService;
    private final SolvedTaskRepository solvedTaskRepository;
    private final AnalyticsRepository analyticsRepository;
    private final EntitlementRepository entitlementRepository;
    private final FlowPolicy flowPolicy;
    private final FlowProperties flowProperties;
    private final Clock flowClock;
    private final StatsService statsService;

    @Override
    @Transactional
    public FlowNextResult nextFlowTask(Long grade, String subject, String source) {
        String userId = getCurrentUserId();
        if (userRepository.findByExternalId(userId).isEmpty()) {
            throw new NotFoundException("Юзера с id " + userId + " не существует!");
        }

        Instant instant = flowClock.instant();
        LocalDateTime now = LocalDateTime.ofInstant(instant, flowClock.getZone());
        LocalDate productDate = instant.atZone(flowProperties.getProductZone()).toLocalDate();
        LocalDateTime from = LocalDateTime.ofInstant(
                productDate.atStartOfDay(flowProperties.getProductZone()).toInstant(), flowClock.getZone());
        LocalDateTime to = LocalDateTime.ofInstant(
                productDate.plusDays(1).atStartOfDay(flowProperties.getProductZone()).toInstant(), flowClock.getZone());

        var entitlement = entitlementRepository.findByUserExternalId(userId)
                .filter(e -> e.getExpiresAt() != null && e.getExpiresAt().isAfter(instant));
        boolean pro = entitlement.isPresent();

        long issuedToday = solvedTaskRepository.countFlowIssuedBetween(userId, from, to);
        int limit = flowProperties.getFreeDailyLimit();

        if (!pro && issuedToday >= limit) {
            statsService.trackFlow(AppEventType.FLOW_LIMIT_REACHED, grade, subject, null, instant);
            return new FlowNextResult(FlowNextResult.State.DAILY_COMPLETED, null, null, 0);
        }

        List<RecentTypeStatsProjection> candidates = new ArrayList<>(
                analyticsRepository.findRecentTypeStats(userId, grade, subject));

        List<String> recentTypes = solvedTaskRepository.findRecentFlowIssued(
                        userId, grade, subject, PageRequest.of(0, flowProperties.getDiversityWindow()))
                .stream().map(FlowIssuedTaskProjection::getTaskType).toList();

        LocalDateTime repeatFrom = LocalDateTime.ofInstant(
                instant.minus(flowProperties.getRepeatAvoidance()), flowClock.getZone());
        Set<Long> excludedIds = solvedTaskRepository.findFlowIssuedTaskIdsSince(
                userId, grade, subject, repeatFrom);

        while (!candidates.isEmpty()) {
            FlowPolicy.Decision decision = flowPolicy.chooseNext(candidates, recentTypes, issuedToday, now)
                    .orElseThrow();
            String type = decision.taskType();
            Set<Long> ids = findTaskIds(grade, type, subject);
            List<TaskEntity> tasks = ids.isEmpty() ? List.of() : taskRepository.findAllById(ids);

            List<TaskEntity> available = filterBySource(tasks, source).stream()
                    .filter(t -> grade.equals(t.getGrade()) && subject.equals(t.getSubject())
                            && type.equals(t.getTaskType()))
                    .filter(t -> !excludedIds.contains(t.getId()))
                    .filter(t -> t.getAnswer() != null && !t.getAnswer().isBlank())
                    .filter(t -> t.getAnswerType() != FipiAnswerType.UNKNOWN
                            && t.getAnswerType() != FipiAnswerType.OPEN_ANSWER)
                    .toList();

            if (available.isEmpty()) {
                candidates.removeIf(s -> type.equals(s.getTaskType()));
                continue;
            }

            TaskEntity task = selectRandom(available, 1).getFirst();

            // Mapping (including lazy images) and issuance stay in this transaction.
            TaskDto dto = TaskDtoMapper.fromEntity(task);

            solvedTaskRepository.saveAndFlush(SolvedTaskEntity.builder()
                    .userId(userId).taskId(task.getId()).externalId(task.getExternalId())
                    .myself(false).correct(null).answeredAt(now)
                    .mode(TaskMode.FLOW).recommendationReason(decision.reason().name()).build());

            if (issuedToday == 0) {
                statsService.trackFlow(AppEventType.FLOW_STARTED, grade, subject, null, instant);
            }

            if (pro) {
                statsService.trackFlow(AppEventType.FLOW_PRO_TASK_ISSUED, grade, subject,
                        entitlement.orElseThrow().getSourcePaymentId(), instant);
            } else if (issuedToday + 1 >= limit) {
                statsService.trackFlow(AppEventType.FLOW_LIMIT_REACHED, grade, subject, null, instant);
            }

            Integer remaining = pro ? null : Math.max(0, limit - (int) issuedToday - 1);
            return new FlowNextResult(FlowNextResult.State.TASK, dto, decision.reason(), remaining);
        }

        Integer remaining = pro ? null : Math.max(0, limit - (int) issuedToday);
        return new FlowNextResult(FlowNextResult.State.NO_TASKS_AVAILABLE, null, null, remaining);
    }


    @TrackEvent(
            value = AppEventType.TASK_BATCH_REQUEST,
            gradeParam = "grade",
            subjectParam = "subject"
    )
    @Override
    public List<TaskDto> generateUniqueVariantByGradeAndTypeAndSubject(
            Long grade, String type, int count, String subject, String source) {

        String userId = getCurrentUserId();
        if (userRepository.findByExternalId(userId).isEmpty()) {
            throw new NotFoundException("Юзера с id " + userId + " не существует!");
        }

        Set<Long> allIds = taskIdCache.getIdsByTypeAndGradeAndSubject(type, grade, subject);
        if (allIds.isEmpty()) {
            List<Long> fromDb = taskRepository.findIdsByGradeAndTaskTypeAndSubject(grade, type, subject);
            if (fromDb.isEmpty()) return Collections.emptyList();
            allIds = Set.copyOf(fromDb);
        }

        List<TaskEntity> allTasks = taskRepository.findAllById(allIds);

        List<TaskEntity> filtered;
        boolean usedFallback = false;

        if (source != null && !source.isBlank()) {
            filtered = allTasks.stream()
                    .filter(t -> source.equalsIgnoreCase(t.getSource()))
                    .toList();
            if (filtered.size() < count) {
                log.warn("⚠️ Source='{}' has only {} tasks for grade={} type={} subject={}, " +
                                "fallback to ALL sources ({} available)",
                        source, filtered.size(), grade, type, subject, allTasks.size());
                filtered = allTasks;
                usedFallback = true;
            }
        } else {
            filtered = allTasks;
        }
        Set<Long> solvedIds = userCache.getSolvedIds(userId, grade, subject);
        List<TaskEntity> available = filtered.stream()
                .filter(t -> !solvedIds.contains(t.getId()))
                .toList();

        if (available.isEmpty()) {
            userCache.clearSolved(userId, grade, subject);
            available = filtered;
        }
        List<TaskEntity> shuffled = new ArrayList<>(available);
        Collections.shuffle(shuffled);
        int limit = Math.min(count, shuffled.size());
        List<TaskEntity> selected = shuffled.subList(0, limit);

        List<Long> selectedIds = selected.stream().map(TaskEntity::getId).toList();
        userCache.addSolvedToCache(userId, selectedIds, grade, subject);
        taskHistoryService.saveIssuedTasksAsync(userId, selectedIds, grade, subject);

        if (usedFallback) {
            log.info("📦 Fallback сработал: выдано {} задач из всех источников " +
                    "(вместо source={})", selected.size(), source);
        }

        return selected.stream()
                .map(TaskDtoMapper::fromEntity)
                .collect(Collectors.toList());
    }
    @Override
    public List<TaskDto> pickTasksForVariant(
            Long grade, String type, int count, String subject, String source) {

        String userId = getCurrentUserId();
        if (userRepository.findByExternalId(userId).isEmpty()) {
            throw new NotFoundException("Юзера с id " + userId + " не существует!");
        }

        Set<Long> allIds = taskIdCache.getIdsByTypeAndGradeAndSubject(type, grade, subject);
        if (allIds.isEmpty()) {
            List<Long> fromDb = taskRepository.findIdsByGradeAndTaskTypeAndSubject(grade, type, subject);
            if (fromDb.isEmpty()) return Collections.emptyList();
            allIds = Set.copyOf(fromDb);
        }

        List<TaskEntity> allTasks = taskRepository.findAllById(allIds);
        List<TaskEntity> filtered;
        if (source != null && !source.isBlank()) {
            filtered = allTasks.stream()
                    .filter(t -> source.equalsIgnoreCase(t.getSource()))
                    .toList();
            if (filtered.size() < count) {
                log.warn("⚠️ Source='{}' fallback in pickTasksForVariant", source);
                filtered = allTasks;
            }
        } else {
            filtered = allTasks;
        }

        List<TaskEntity> shuffled = new ArrayList<>(filtered);
        Collections.shuffle(shuffled);
        int limit = Math.min(count, shuffled.size());
        List<TaskEntity> selected = shuffled.subList(0, limit);

        return selected.stream()
                .map(TaskDtoMapper::fromEntity)
                .collect(Collectors.toList());
    }


    @TrackEvent(
            value = AppEventType.TASK_VIEW,
            gradeParam = "grade",
            subjectParam = "subject"
    )
    @Override
    public TaskDto getTaskByExternalIdAndGradeAndSubject(String taskId, Long grade, String subject, String source) {
        TaskEntity task = taskRepository.findByExternalIdAndGradeAndSubjectAndSource(taskId, grade, subject, source)
                .orElseThrow(() -> new NotFoundException("Такого задания нет"));

        return TaskDtoMapper.fromEntity(task);
    }

    private String getCurrentUserId() {
        return (String) SecurityContextHolder
                .getContext()
                .getAuthentication()
                .getPrincipal();
    }

    private Set<Long> findTaskIds(Long grade, String type, String subject) {
        Set<Long> ids = taskIdCache.getIdsByTypeAndGradeAndSubject(type, grade, subject);
        if (!ids.isEmpty()) return ids;
        return Set.copyOf(taskRepository.findIdsByGradeAndTaskTypeAndSubject(grade, type, subject));
    }

    private List<TaskEntity> filterBySource(List<TaskEntity> tasks, String source) {
        if (source == null || source.isBlank()) return tasks;
        return tasks.stream().filter(t -> source.equalsIgnoreCase(t.getSource())).toList();
    }

    private List<TaskEntity> selectRandom(List<TaskEntity> available, int count) {
        List<TaskEntity> shuffled = new ArrayList<>(available);
        Collections.shuffle(shuffled);
        return shuffled.subList(0, Math.min(count, shuffled.size()));
    }

}