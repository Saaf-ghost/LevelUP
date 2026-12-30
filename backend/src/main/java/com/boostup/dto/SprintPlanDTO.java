package com.boostup.dto;

import java.util.List;

public record SprintPlanDTO(
        Long projectId,
        Integer targetPoints,
        String source,
        String reason,
        boolean coldStart,
        Integer averageCompletedPoints,
        Integer completedSprintCount,
        Integer teamCapacityPoints,
        List<Long> requirementIds,
        List<SprintPlanItemDTO> items
) {
}
