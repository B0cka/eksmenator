package com.B0cka.ege.dto.response;

import java.util.List;

public record TaskHintsResponse(
        String taskId,
        boolean pro,
        HintQuotaDto quota,
        List<TaskHintDto> hints
) {}
