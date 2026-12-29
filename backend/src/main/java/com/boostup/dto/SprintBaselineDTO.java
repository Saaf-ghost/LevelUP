package com.boostup.dto;

import java.time.LocalDateTime;
import java.util.List;

public record SprintBaselineDTO(
        Long sprintId,
        Long projectId,
        Integer plannedPoints,
        Integer scopePoints,
        Integer taskCount,
        Integer requirementCount,
        List<Long> requirementIds,
        LocalDateTime capturedAt
) {
}
