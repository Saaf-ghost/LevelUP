package com.boostup.dto;

public record StalledWorkDTO(
        Long taskId,
        String title,
        Long assigneeId,
        String assigneeName,
        String status,
        Double hoursInStatus,
        Double hoursSinceActivity,
        Integer thresholdHours,
        boolean stalled,
        String supportHint
) {
}
