package com.B0cka.hints.pipeline;

import com.B0cka.common.answer.AnswerMatcher;
import com.B0cka.hints.ai.ChatModel;
import com.B0cka.hints.ai.ModelCallException;
import com.B0cka.hints.model.GeneratedHint;
import com.B0cka.hints.model.HintStatus;
import com.B0cka.hints.model.TaskForHints;
import com.B0cka.hints.model.TaskResult;
import com.B0cka.hints.pipeline.ModelOutputParser.CriticVerdict;
import com.B0cka.hints.pipeline.ModelOutputParser.HintDraft;
import com.B0cka.hints.pipeline.ModelOutputParser.SolveOutput;
import com.B0cka.hints.pipeline.ModelOutputParser.Verdict;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Одно задание: solver решает → программная сверка с ege_tasks.answer → solver режет решение
 * на 3 подсказки → critic (другая модель) проверяет → статусы. В БД ничего не пишет.
 * <p>
 * Сбой на этапах решения/нарезки пробрасывается (задание уйдёт в ERROR).
 * Сбой критика не роняет задание: подсказки сохраняются как PENDING.
 */
@Slf4j
@Component
public class HintPipeline {

    private final ChatModel solver;
    private final ChatModel critic;
    private final HintPrompts prompts;
    private final ModelOutputParser parser;

    public HintPipeline(@Qualifier("solverModel") ChatModel solver,
                        @Qualifier("criticModel") ChatModel critic,
                        HintPrompts prompts,
                        ModelOutputParser parser) {
        this.solver = solver;
        this.critic = critic;
        this.prompts = prompts;
        this.parser = parser;
    }

    public String solverModel() {
        return solver.model();
    }

    public TaskResult process(TaskForHints task) {
        com.B0cka.hints.ai.AiCallContext.stage("solve");
        SolveOutput solved = parser.parseSolve(solver.complete(prompts.solve(task)));

        if (!AnswerMatcher.matches(task.subject(), task.answer(), solved.answer())) {
            log.info("✖ {}: ответ модели {} ≠ {}", task.externalId(), solved.answer(), task.answer());
            return TaskResult.mismatch(solved.answer(), solved.solution());
        }

        com.B0cka.hints.ai.AiCallContext.stage("split");
        List<HintDraft> drafts = parser.parseHints(solver.complete(prompts.split(task, solved.solution())));
        Map<Integer, Verdict> verdicts = review(task, drafts);

        List<GeneratedHint> hints = drafts.stream()
                .map(d -> decide(task, d, verdicts.get(d.level())))
                .toList();
        return TaskResult.written(solved.answer(), solved.solution(), hints);
    }

    private Map<Integer, Verdict> review(TaskForHints task, List<HintDraft> drafts) {
        com.B0cka.hints.ai.AiCallContext.stage("critic");
        try {
            return parser.parseVerdicts(critic.complete(prompts.critic(task, drafts)));
        } catch (ModelCallException | ModelOutputException e) {
            log.warn("⚠ {}: критик не ответил ({}), подсказки останутся PENDING", task.externalId(), e.getMessage());
            return Map.of();
        }
    }

    private GeneratedHint decide(TaskForHints task, HintDraft draft, Verdict verdict) {
        String criticModel = verdict != null ? critic.model() : null;
        List<String> problems = new ArrayList<>();
        if (SpoilerGuard.containsAnswer(task.subject(), task.answer(), draft.text())) {
            problems.add("Содержит правильный ответ " + task.answer());
        }
        FormatGuard.violations(draft.text()).forEach(v -> problems.add("Формат: " + v));
        if (!problems.isEmpty()) {
            String note = String.join("; ", problems)
                    + (verdict != null && verdict.note() != null ? "; критик: " + verdict.note() : "");
            return new GeneratedHint(draft.level(), draft.text(), HintStatus.FLAGGED, note, criticModel);
        }
        if (verdict == null) {
            return new GeneratedHint(draft.level(), draft.text(), HintStatus.PENDING, null, null);
        }
        if (verdict.verdict() == CriticVerdict.OK) {
            return new GeneratedHint(draft.level(), draft.text(), HintStatus.VERIFIED, null, criticModel);
        }
        String note = verdict.verdict() + (verdict.note() != null ? ": " + verdict.note() : "");
        return new GeneratedHint(draft.level(), draft.text(), HintStatus.FLAGGED, note, criticModel);
    }
}
