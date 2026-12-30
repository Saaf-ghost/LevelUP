package com.boostup.dto;

public record SprintPlanItemDTO(
        Long requirementId,
        String title,
        Integer points,
        Integer taskCount
) {
}
