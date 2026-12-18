package com.B0cka.ege.service.flow;

import com.B0cka.ege.dto.response.TaskDto;
import com.B0cka.ege.enums.FlowReason;
import com.fasterxml.jackson.annotation.JsonInclude;


@JsonInclude(JsonInclude.Include.ALWAYS)
public record FlowNextResult(State state, TaskDto task, FlowReason reason, Integer remainingFree) {
    public enum State { TASK, DAILY_COMPLETED, NO_TASKS_AVAILABLE }
}