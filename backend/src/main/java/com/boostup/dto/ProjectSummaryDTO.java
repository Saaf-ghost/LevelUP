package com.boostup.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Deterministic quick summary built from stored project data. */
public record ProjectSummaryDTO(
        Long projectId,
        String projectName,
        LocalDateTime generatedAt,
        String overallStatus,
        Integer healthScore,
        String healthLabel,
        String headline,
        String summary,
        Integer totalTasks,
        Integer doneTasks,
        Integer inProgressTasks,
        Integer todoTasks,
        Integer totalPoints,
        Integer donePoints,
        Integer completionPct,
        Integer requirementsTotal,
        Integer requirementsDone,
        Integer sprintTotalDays,
        Integer sprintDaysLeft,
        Integer sprintOverdueDays,
        List<String> highlights,
        List<String> risks,
        List<String> recommendations,
        Double estimatedSprintsRemaining,
        LocalDate estimatedCompletionDate,
        Integer averageVelocityPoints,
        Integer completedSprintCount,
        String etaNote
) {
}
