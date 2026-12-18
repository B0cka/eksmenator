package com.B0cka.hints.model;

public record TaskForHints(
        long id,
        String externalId,
        String subject,
        String taskType,
        String formulation,
        String questionHtml,
        String answer,
        String taskHash
) {

    public String condition() {
        return formulation != null && !formulation.isBlank() ? formulation : questionHtml;
    }
}
