package com.boostup.dto;

import java.time.LocalDateTime;

public record SprintAlarmDTO(
        Long sprintId,
        String riskLevel,
        Integer score,
        String reason,
        String lastNotifiedLevel,
        LocalDateTime lastNotifiedAt,
        LocalDateTime evaluatedAt
) {
}
