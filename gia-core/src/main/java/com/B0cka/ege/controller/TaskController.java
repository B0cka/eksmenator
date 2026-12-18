package com.B0cka.ege.controller;

import com.B0cka.ege.dto.response.TaskDto;
import com.B0cka.ege.ex.NotFoundException;
import com.B0cka.ege.service.TaskService;
import com.B0cka.ege.service.flow.FlowNextResult;
import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;


@RestController
@RequiredArgsConstructor
public class TaskController {

    private final TaskService taskService;

    @PreAuthorize("hasRole('USER') or hasRole('CONUSER') or hasRole('GOD_MODE')")
    @PostMapping("/{grade}/tasks/flow/next")
    public ResponseEntity<FlowNextResult> nextFlowTask(
            @PathVariable("grade") String grade,
            @Parameter(required = true, description = "Предмет, например rus")
            @RequestParam(value = "subject", required = false) String subject,
            @RequestParam(value = "source", required = false) String source) {

        Long numericGrade = switch (grade) {
            case "ege" -> 11L;
            case "oge" -> 9L;
            default -> throw new NotFoundException("Неизвестный grade = " + grade);
        };

        if (subject == null || subject.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Параметр subject обязателен");
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(taskService.nextFlowTask(numericGrade, subject, source));
    }

    @PreAuthorize("hasRole('USER') or hasRole('CONUSER') or hasRole('GOD_MODE')")
    @GetMapping("{grade}/tasks/{type}/{count}/{subject}")
    public List<TaskDto> getTasks(
            @PathVariable String type,
            @PathVariable int count,
            @PathVariable String subject,
            @PathVariable String grade,
            @RequestParam(required = false) String source) {

        return switch (grade) {
            case "ege" -> taskService.generateUniqueVariantByGradeAndTypeAndSubject(11L, type, count, subject, source);
            case "oge" -> taskService.generateUniqueVariantByGradeAndTypeAndSubject(9L, type, count, subject, source);
            default -> throw new NotFoundException("Неизвестный grade = " + grade);
        };

    }

    @PreAuthorize("hasRole('USER') or hasRole('CONUSER') or hasRole('GOD_MODE')")
    @GetMapping("{grade}/task/{taskId}/{subject}")
    public TaskDto getTaskById(@PathVariable String taskId,
                               @PathVariable String subject,
                               @PathVariable String grade,
                               @RequestParam(required = false) String source) {

        return switch (grade) {
            case "ege" -> taskService.getTaskByExternalIdAndGradeAndSubject(taskId, 11L, subject, source);
            case "oge" -> taskService.getTaskByExternalIdAndGradeAndSubject(taskId, 9L, subject, source);
            default -> throw new NotFoundException("Неизвестный grade = " + grade);
        };

    }
}