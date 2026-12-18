package com.B0cka.hints.runner;

import com.B0cka.hints.config.HintRunProperties;
import com.B0cka.hints.model.GeneratedHint;
import com.B0cka.hints.model.GenerationOutcome;
import com.B0cka.hints.model.TaskForHints;
import com.B0cka.hints.model.TaskResult;
import com.B0cka.hints.pipeline.HintPipeline;
import com.B0cka.hints.repository.HintRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class HintGenerationRunner implements ApplicationRunner {

    private static final String PILOT_SUBJECT = "math";

    private final HintRunProperties run;
    private final HintRepository repository;
    private final HintPipeline pipeline;
    private final TransactionTemplate transactionTemplate;
    private final com.B0cka.hints.ai.AiUsageRecorder usageRecorder;

    @Override
    public void run(ApplicationArguments args) {
        if (!PILOT_SUBJECT.equals(run.getSubject())) {
            throw new IllegalStateException("Промпты пилота только для math, получено: " + run.getSubject());
        }

        List<TaskForHints> tasks = repository.findCandidates(run);
        log.info("▶ Прогон: subject={}, types={}, skipFigures={}, dryRun={}, promptVersion={}, regenerate={}, кандидатов={}",
                run.getSubject(), run.getTaskTypes().isEmpty() ? "все" : run.getTaskTypes(),
                run.isSkipFigures(), run.isDryRun(), run.getPromptVersion(), run.isRegenerate(), tasks.size());

        Map<String, Integer> stats = new TreeMap<>();
        java.util.UUID runId = java.util.UUID.randomUUID();
        for (TaskForHints task : tasks) {
            TaskResult result;
            com.B0cka.hints.ai.AiCallContext.set(new com.B0cka.hints.ai.AiCallContext(
                    runId,task.id(),run.getPromptVersion(),run.isDryRun(),"solve"));
            try { result = processSafely(task); }
            finally { com.B0cka.hints.ai.AiCallContext.clear(); }
            // Usage/results are persisted even in dry-run; it only suppresses publishing hints.
            usageRecorder.result(runId,task.id(),run.isDryRun(),result);

            stats.merge(result.outcome().name(), 1, Integer::sum);
            result.hints().forEach(h -> stats.merge("hint." + h.status().name(), 1, Integer::sum));
            report(task, result);

            if (!run.isDryRun()) {
                persist(task, result);
            }
        }

        log.info("■ Итог{}: {}", run.isDryRun() ? " (dry-run, в БД ничего не записано)" : "", stats);
    }

    private TaskResult processSafely(TaskForHints task) {
        try {
            return pipeline.process(task);
        } catch (RuntimeException e) {
            log.error("✖ {}: {}", task.externalId(), e.getMessage(), e);
            return TaskResult.error(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private void persist(TaskForHints task, TaskResult result) {
        transactionTemplate.executeWithoutResult(status -> {
            if (result.outcome() == GenerationOutcome.HINTS_WRITTEN) {
                repository.saveHints(task, result.hints(), pipeline.solverModel(), run.getPromptVersion(),
                        run.isRegenerate());
            } else {
                int stale = repository.flagStaleHints(task);
                if (stale > 0) {
                    log.warn("⚠ {}: {} подсказок от прошлой версии задания помечены FLAGGED", task.externalId(), stale);
                }
            }
            repository.log(task, result.outcome(), result.modelAnswer(), result.solutionText(),
                    pipeline.solverModel());
        });
    }

    private void report(TaskForHints task, TaskResult result) {
        log.info("● {} (id={}, тип {}): {}", task.externalId(), task.id(), task.taskType(), result.outcome());
        for (GeneratedHint h : result.hints()) {
            log.info("    [{}] {}{}: {}", h.level(), h.status(),
                    h.criticNote() != null ? " (" + h.criticNote() + ")" : "", h.body());
        }
    }
}
