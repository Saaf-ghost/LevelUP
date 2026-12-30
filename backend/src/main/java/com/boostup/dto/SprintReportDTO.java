package com.boostup.dto;

import java.time.LocalDate;
import java.util.List;

/** Deterministic quick report for one sprint, compared with its stored baseline. */
public record SprintReportDTO(
        Long sprintId,
        Long projectId,
        String objective,
        String status,
        LocalDate startDate,
        LocalDate endDate,
        Integer plannedPoints,
        Integer scopePoints,
        Integer completedPoints,
        Integer remainingPoints,
        Integer taskCount,
        Integer doneTasks,
        Integer openTasks,
        Integer healthScore,
        String healthLabel,
        boolean baselineAvailable,
        Integer baselineScopePoints,
        Integer baselineTaskCount,
        List<String> unfinishedTasks,
        List<String> highlights,
        List<String> risks,
        List<String> recommendations
) {
}
