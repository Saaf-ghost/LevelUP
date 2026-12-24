package com.boostup.dto;

import java.util.Map;

/** Message sent over RabbitMQ to start an in-depth project summary on the AI worker. */
public record SummaryJobMessageDTO(
        String jobId,
        Long projectId,
        Map<String, Object> facts
) {
}
