package com.boostup.service;

import com.boostup.dto.HealthDTO;
import com.boostup.dto.SprintReportDTO;
import com.boostup.model.Sprint;
import com.boostup.model.SprintBaseline;
import com.boostup.model.Task;
import com.boostup.repository.SprintBaselineRepository;
import com.boostup.repository.SprintRepository;
import com.boostup.repository.TaskRepository;
import com.boostup.service.factory.MetricCalculatorFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** Deterministic sprint report built from tasks and the scope baseline captured at sprint start. */
@Service
public class SprintReportService {

    private final SprintRepository sprintRepository;
    private final TaskRepository taskRepository;
    private final SprintBaselineRepository baselineRepository;
    private final MetricFormulaCalculator calculator;
    private final AuthorizationService authorizationService;

    public SprintReportService(
            SprintRepository sprintRepository,
            TaskRepository taskRepository,
            SprintBaselineRepository baselineRepository,
            MetricFormulaCalculator calculator,
            AuthorizationService authorizationService
    ) {
        this.sprintRepository = sprintRepository;
        this.taskRepository = taskRepository;
        this.baselineRepository = baselineRepository;
        this.calculator = calculator;
        this.authorizationService = authorizationService;
    }

    @Transactional(readOnly = true)
    public SprintReportDTO getQuickReport(Long sprintId) {
        Sprint sprint = sprintRepository.findById(sprintId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sprint not found"));
        authorizationService.requireProjectViewer(sprint.getProject().getId());

        List<Task> tasks = taskRepository.findBySprintSprintId(sprintId);
        SprintBaseline baseline = baselineRepository.findBySprintId(sprintId).orElse(null);

        int plannedPoints = baseline != null && baseline.getPlannedPoints() != null
                ? baseline.getPlannedPoints()
                : (sprint.getPointsPlanned() == null ? 0 : sprint.getPointsPlanned());
        int scopePoints = tasks.stream()
                .mapToInt(task -> task.getEffortPoints() == null ? 0 : task.getEffortPoints())
                .sum();
        int completedPoints = tasks.stream()
                .filter(task -> task.getStatus() == Task.TaskStatus.DONE)
                .mapToInt(task -> task.getEffortPoints() == null ? 0 : task.getEffortPoints())
                .sum();
        int remainingPoints = scopePoints - completedPoints;
        int doneTasks = (int) tasks.stream().filter(task -> task.getStatus() == Task.TaskStatus.DONE).count();
        int openTasks = tasks.size() - doneTasks;

        List<String> unfinishedTasks = tasks.stream()
                .filter(task -> task.getStatus() != Task.TaskStatus.DONE)
                .map(Task::getTitle)
                .limit(10)
                .toList();

        HealthDTO health = (HealthDTO) MetricCalculatorFactory.getCalculator("health")
                .calculate(sprint, tasks, calculator);

        List<String> highlights = new ArrayList<>();
        List<String> risks = new ArrayList<>();
        List<String> recommendations = new ArrayList<>();

        if (!tasks.isEmpty()) {
            int completionPct = scopePoints > 0 ? (int) Math.round((completedPoints * 100.0) / scopePoints) : 0;
            highlights.add(completedPoints + " of " + scopePoints + " points are done (" + completionPct + "%).");
            highlights.add(doneTasks + " of " + tasks.size() + " tasks are done.");
        } else {
            highlights.add("This sprint had no tasks.");
        }
        if (baseline != null) {
            highlights.add("Sprint started with " + baseline.getScopePoints() + " points in scope across "
                    + baseline.getRequirementCount() + " requirement" + (baseline.getRequirementCount() == 1 ? "" : "s")
                    + " and " + baseline.getTaskCount() + " tasks.");
        }

        if (openTasks > 0) {
            risks.add(openTasks + " task" + (openTasks == 1 ? " was" : "s were") + " not finished, with "
                    + remainingPoints + " point" + (remainingPoints == 1 ? "" : "s") + " left open.");
        }
        if (baseline != null && baseline.getScopePoints() != null && scopePoints != baseline.getScopePoints()) {
            risks.add("Sprint scope changed from " + baseline.getScopePoints() + " to " + scopePoints + " points since start.");
        }
        if (sprint.getSprintStatus() == Sprint.SprintStatus.ACTIVE && sprint.getEndDate() != null
                && LocalDate.now().isAfter(sprint.getEndDate()) && remainingPoints > 0) {
            long overdueDays = ChronoUnit.DAYS.between(sprint.getEndDate(), LocalDate.now());
            risks.add("The sprint is " + overdueDays + " day" + (overdueDays == 1 ? "" : "s")
                    + " past its end date with " + remainingPoints + " point" + (remainingPoints == 1 ? "" : "s") + " open.");
        }
        if (!"HEALTHY".equals(health.statusLabel())) {
            risks.add("Health score is " + health.score() + "/100 (" + health.statusLabel().replace('_', ' ') + ").");
        }

        if (openTasks > 0) {
            recommendations.add("Review the unfinished tasks and plan them into the next sprint.");
        }
        if (baseline != null && baseline.getScopePoints() != null && scopePoints != baseline.getScopePoints()) {
            recommendations.add("Check why scope changed during the sprint and keep the scope fixed next time.");
        }
        if ("CRITICAL".equals(health.statusLabel())) {
            recommendations.add("Review bottlenecks and rebalance workload before the next sprint.");
        }
        if (recommendations.isEmpty()) {
            recommendations.add("Keep the same pace and scope size in the next sprint.");
        }

        return new SprintReportDTO(
                sprint.getSprintId(),
                sprint.getProject().getId(),
                sprint.getObjective(),
                sprint.getSprintStatus().name(),
                sprint.getStartDate(),
                sprint.getEndDate(),
                plannedPoints,
                scopePoints,
                completedPoints,
                remainingPoints,
                tasks.size(),
                doneTasks,
                openTasks,
                health.score(),
                health.statusLabel(),
                baseline != null,
                baseline == null ? null : baseline.getScopePoints(),
                baseline == null ? null : baseline.getTaskCount(),
                unfinishedTasks,
                limit(highlights, 5),
                limit(risks, 5),
                limit(recommendations, 5)
        );
    }

    private List<String> limit(List<String> values, int max) {
        return values.size() <= max ? values : new ArrayList<>(values.subList(0, max));
    }
}
