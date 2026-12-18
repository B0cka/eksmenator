package com.B0cka.ege.dto.request;

import jakarta.validation.constraints.*;
import java.util.UUID;

public record ProductEventRequest(
        @NotNull UUID eventId, @NotNull UUID sessionId,
        @NotNull @Pattern(regexp = "PRO_OFFER_VIEWED|PRO_OFFER_CLICKED|HINT_REVEALED|PRO_FEATURE_USED") String eventType,
        @NotNull @Pattern(regexp = "flow|hint|pricing|analysis") String source,
        @Pattern(regexp = "[a-zA-Z0-9_-]{1,80}") String campaign,
        @Min(9) @Max(11) Long grade,
        @Pattern(regexp = "math|rus|social|history") String subject,
        @Size(max = 255) String taskRef,
        @Min(1) @Max(3) Integer hintLevel) {}
