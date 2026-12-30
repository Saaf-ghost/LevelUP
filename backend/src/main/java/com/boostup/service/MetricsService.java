package com.boostup.service;

import com.boostup.dto.BottleneckDTO;
import com.boostup.dto.CapacityDTO;
import com.boostup.model.DecisionNote;
import com.boostup.dto.HealthDTO;
import com.boostup.dto.StalledWorkDTO;
import com.boostup.dto.StalledWorkGroupDTO;
import com.boostup.dto.StalledWorkReportDTO;
import com.boostup.dto.VelocityDTO;
import com.boostup.dto.VelocityTrendDTO;
import com.boostup.dto.WorkloadDTO;
import com.boostup.model.Projet;
import com.boostup.model.Sprint;
import com.boostup.model.SprintMetricSnapshot;
import com.boostup.model.Task;
import com.boostup.model.TaskStatusHistory;
import com.boostup.model.User;
import com.boostup.repository.ProjetRepository;
import com.boostup.repository.SprintMetricSnapshotRepository;
import com.boostup.repository.SprintRepository;
import com.boostup.repository.TaskRepository;
import com.boostup.repository.TaskStatusHistoryRepository;
import com.boostup.service.factory.MetricCalculatorFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class MetricsService {
    private final SprintRepository sprintRepository;
    private final ProjetRepository projetRepository;
    private final TaskRepository taskRepository;
    private final SprintMetricSnapshotRepository snapshotRepository;
    private final TaskStatusHistoryRepository statusHistoryRepository;
    private final MetricFormulaCalculator calculator;
    private final AuthorizationService authorizationService;
    private final SprintAlarmService sprintAlarmService;
    private final int reviewThresholdHours;
    private final int stalledActivityHours;

    public MetricsService(
            SprintRepository sprintRepository,
            ProjetRepository projetRepository,
            TaskRepository taskRepository,
            SprintMetricSnapshotRepository snapshotRepository,
            TaskStatusHistoryRepository statusHistoryRepository,
            MetricFormulaCalculator calculator,
            AuthorizationService authorizationService,
            SprintAlarmService sprintAlarmService,
            @Value("${app.metrics.review-threshold-hours:24}") int reviewThresholdHours,
            @Value("${app.metrics.stalled-activity-hours:24}") int stalledActivityHours
    ) {
        this.sprintRepository = sprintRepository;
        this.projetRepository = projetRepository;
        this.taskRepository = taskRepository;
        this.snapshotRepository = snapshotRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.calculator = calculator;
        this.authorizationService = authorizationService;
        this.sprintAlarmService = sprintAlarmService;
        this.reviewThresholdHours = reviewThresholdHours;
        this.stalledActivityHours = stalledActivityHours;
    }

    public CapacityDTO getCapacity(Long sprintId) {
        Sprint sprint = getSprint(sprintId);
        int planned = sprint.getPointsPlanned() == null ? 0 : sprint.getPointsPlanned();

        List<Task> tasks = taskRepository.findBySprintSprintId(sprintId);
        Map<Long, User> users = new LinkedHashMap<>();
        if (sprint.getProject() != null && sprint.getProject().getMembers() != null) {
            for (User member : sprint.getProject().getMembers()) {
                users.put(member.getId(), member);
            }
        }
        for (Task task : tasks) {
            if (task.getAssignee() != null) {
                users.put(task.getAssignee().getId(), task.getAssignee());
            }
        }

        int totalCapacity = users.values().stream()
                .map(User::getCapacityPoints)
                .mapToInt(val -> val == null ? 0 : val)
                .sum();
        int remaining = totalCapacity - planned;
        return new CapacityDTO(planned, totalCapacity, remaining, planned > totalCapacity);
    }

    @SuppressWarnings("unchecked")
    public VelocityDTO getVelocity(Long sprintId) {
        Sprint sprint = getSprint(sprintId);
        List<Task> tasks = taskRepository.findBySprintSprintId(sprintId);
        return (VelocityDTO) MetricCalculatorFactory.getCalculator("velocity").calculate(sprint, tasks, calculator);
    }

    @SuppressWarnings("unchecked")
    public List<WorkloadDTO> getWorkload(Long sprintId) {
        Sprint sprint = getSprint(sprintId);
        List<Task> tasks = taskRepository.findBySprintSprintId(sprintId);
        return (List<WorkloadDTO>) MetricCalculatorFactory.getCalculator("workload").calculate(sprint, tasks, calculator);
    }

    public List<BottleneckDTO> getBottlenecks(Long sprintId) {
        getSprint(sprintId);
        LocalDateTime now = LocalDateTime.now();
        return taskRepository.findBySprintSprintIdAndStatus(sprintId, Task.TaskStatus.IN_PROGRESS).stream()
                .map(task -> toBottleneck(task, now))
                .filter(bottleneck -> bottleneck.hoursInCurrentStatus() >= reviewThresholdHours)
                .toList();
    }

    @Transactional(readOnly = true)
    public StalledWorkReportDTO getStalledWork(Long sprintId) {
        Sprint sprint = getSprint(sprintId);
        LocalDateTime now = LocalDateTime.now();
        List<Task> inProgress = taskRepository.findBySprintSprintIdAndStatus(sprint.getSprintId(), Task.TaskStatus.IN_PROGRESS);

        Map<Long, String> names = new LinkedHashMap<>();
        Map<Long, List<StalledWorkDTO>> byAssignee = new LinkedHashMap<>();
        int totalFlagged = 0;
        int totalStalled = 0;
        for (Task task : inProgress) {
            LocalDateTime since = task.getStatusChangedAt() == null ? task.getUpdatedAt() : task.getStatusChangedAt();
            double hoursInStatus = hoursBetween(since, now);
            if (hoursInStatus < reviewThresholdHours) {
                continue;
            }
            double hoursSinceActivity = hoursBetween(latestActivity(task), now);
            boolean stalled = hoursSinceActivity >= stalledActivityHours;
            Long assigneeId = task.getAssignee() == null ? null : task.getAssignee().getId();
            String assigneeName = task.getAssignee() == null ? "Unassigned" : task.getAssignee().getFullName();
            String hint = stalled
                    ? "No activity for " + round(hoursSinceActivity / 24.0) + " days. Offer support or check for a blocker."
                    : null;

            StalledWorkDTO item = new StalledWorkDTO(
                    task.getId(),
                    task.getTitle(),
                    assigneeId,
                    assigneeName,
                    task.getStatus().name(),
                    round(hoursInStatus),
                    round(hoursSinceActivity),
                    reviewThresholdHours,
                    stalled,
                    hint
            );
            totalFlagged++;
            if (stalled) {
                totalStalled++;
            }
            names.putIfAbsent(assigneeId, assigneeName);
            byAssignee.computeIfAbsent(assigneeId, key -> new ArrayList<>()).add(item);
        }

        List<StalledWorkGroupDTO> groups = new ArrayList<>();
        for (Map.Entry<Long, List<StalledWorkDTO>> entry : byAssignee.entrySet()) {
            List<StalledWorkDTO> tasks = entry.getValue().stream()
                    .sorted(Comparator.comparing(StalledWorkDTO::hoursInStatus).reversed())
                    .toList();
            int stalledCount = (int) tasks.stream().filter(StalledWorkDTO::stalled).count();
            groups.add(new StalledWorkGroupDTO(
                    entry.getKey(),
                    names.get(entry.getKey()),
                    tasks.size(),
                    stalledCount,
                    tasks
            ));
        }
        groups.sort(Comparator
                .comparing(StalledWorkGroupDTO::stalledCount, Comparator.reverseOrder())
                .thenComparing(group -> group.tasks().isEmpty() ? 0.0 : group.tasks().get(0).hoursInStatus(), Comparator.reverseOrder()));

        return new StalledWorkReportDTO(reviewThresholdHours, stalledActivityHours, totalFlagged, totalStalled, groups);
    }

    /** Latest recorded activity on a task: status changes and decision notes. */
    private LocalDateTime latestActivity(Task task) {
        LocalDateTime latest = task.getStatusChangedAt();
        if (task.getStatusHistory() != null) {
            for (TaskStatusHistory entry : task.getStatusHistory()) {
                if (entry.getChangedAt() != null && (latest == null || entry.getChangedAt().isAfter(latest))) {
                    latest = entry.getChangedAt();
                }
            }
        }
        if (task.getDecisionNotes() != null) {
            for (DecisionNote note : task.getDecisionNotes()) {
                if (note.getCreatedAt() != null && (latest == null || note.getCreatedAt().isAfter(latest))) {
                    latest = note.getCreatedAt();
                }
            }
        }
        return latest == null ? (task.getUpdatedAt() == null ? LocalDateTime.now() : task.getUpdatedAt()) : latest;
    }

    private double hoursBetween(LocalDateTime from, LocalDateTime to) {
        if (from == null) {
            return 0.0;
        }
        return Math.max(0.0, Duration.between(from, to).toMinutes() / 60.0);
    }

    public HealthDTO getHealth(Long sprintId) {
        Sprint sprint = getSprint(sprintId);
        List<Task> tasks = taskRepository.findBySprintSprintId(sprintId);
        HealthDTO health = (HealthDTO) MetricCalculatorFactory.getCalculator("health").calculate(sprint, tasks, calculator);

        VelocityDTO velocity = getVelocity(sprintId);
        saveSnapshot(sprintId, velocity, health.score());

        return health;
    }

    public List<VelocityTrendDTO> getVelocityTrend(Long projectId, int limit) {
        Projet project = projetRepository.findById(projectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        authorizationService.requireProjectViewer(project.getId());
        int safeLimit = limit <= 0 ? 5 : limit;
        return sprintRepository.findByProjectIdOrderByEndDateDesc(project.getId()).stream()
                .limit(safeLimit)
                .map(sprint -> {
                    VelocityDTO velocity = getVelocity(sprint.getSprintId());
                    return new VelocityTrendDTO(
                            sprint.getSprintId(),
                            sprint.getObjective(),
                            sprint.getEndDate(),
                            velocity.plannedPoints(),
                            velocity.completedPoints(),
                            velocity.velocityRatio()
                    );
                })
                .sorted(Comparator.comparing(VelocityTrendDTO::endDate))
                .toList();
    }

    public Map<String, Object> getProjectMetrics(Long projectId) {
        Projet project = projetRepository.findById(projectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        authorizationService.requireProjectViewer(project.getId());

        List<Task> allTasks = taskRepository.findBySprintProjectId(projectId);
        long todoCount = allTasks.stream().filter(t -> t.getStatus() == Task.TaskStatus.TODO).count();
        long inProgressCount = allTasks.stream().filter(t -> t.getStatus() == Task.TaskStatus.IN_PROGRESS).count();
        long doneCount = allTasks.stream().filter(t -> t.getStatus() == Task.TaskStatus.DONE).count();

        Map<String, Long> completionRatios = new LinkedHashMap<>();
        completionRatios.put("TODO", todoCount);
        completionRatios.put("IN_PROGRESS", inProgressCount);
        completionRatios.put("DONE", doneCount);

        List<VelocityTrendDTO> velocityPatterns = getVelocityTrend(projectId, 5);

        Sprint activeSprint = sprintRepository.findByProjectIdAndIsActive(projectId, true).orElse(null);
        List<Map<String, Object>> burndown = new ArrayList<>();

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("projectId", projectId);
        metrics.put("completionRatios", completionRatios);
        metrics.put("velocityPatterns", velocityPatterns);
        metrics.put("burndownPoints", burndown);

        if (activeSprint == null) {
            return metrics;
        }

        List<Task> activeTasks = taskRepository.findBySprintSprintId(activeSprint.getSprintId());
        int totalPoints = activeTasks.stream()
                .mapToInt(t -> t.getEffortPoints() == null ? 0 : t.getEffortPoints())
                .sum();

        // Replay the recorded status history instead of guessing a curve, so a reopened
        // task reappears in the burndown on the day it was reopened.
        List<Long> taskIds = activeTasks.stream().map(Task::getId).toList();
        Map<Long, List<TaskStatusHistory>> historiesByTask = new LinkedHashMap<>();
        if (!taskIds.isEmpty()) {
            for (TaskStatusHistory history : statusHistoryRepository.findByTaskIdInOrderByChangedAtAsc(taskIds)) {
                historiesByTask
                        .computeIfAbsent(history.getTask().getId(), key -> new ArrayList<>())
                        .add(history);
            }
        }

        LocalDate today = LocalDate.now();
        LocalDate start = activeSprint.getStartDate() == null ? today : activeSprint.getStartDate();
        LocalDate end = activeSprint.getEndDate() == null || activeSprint.getEndDate().isBefore(start)
                ? start
                : activeSprint.getEndDate();
        // An active sprint keeps burning down past its planned end: replay through today
        // so late status changes still show on the chart instead of freezing at the end date.
        LocalDate rangeEnd = end.isAfter(today) ? end : today;
        LocalDate current = start;
        while (!current.isAfter(rangeEnd)) {
            LocalDate dateCopy = current;
            int remaining = activeTasks.stream()
                    .filter(task -> statusOn(task, historiesByTask.get(task.getId()), dateCopy) != Task.TaskStatus.DONE)
                    .mapToInt(task -> task.getEffortPoints() == null ? 0 : task.getEffortPoints())
                    .sum();

            Map<String, Object> point = new LinkedHashMap<>();
            point.put("day", dateCopy.toString());
            point.put("remainingPoints", Math.max(0, remaining));
            burndown.add(point);

            current = current.plusDays(1);
        }

        var health = (HealthDTO) MetricCalculatorFactory.getCalculator("health")
                .calculate(activeSprint, activeTasks, calculator);
        metrics.put("activeSprintId", activeSprint.getSprintId());
        metrics.put("activeSprintHealthScore", health.score());
        metrics.put("activeSprintHealth", health);
        metrics.put("activeSprintStartDate", start.toString());
        metrics.put("activeSprintEndDate", end.toString());
        metrics.put("activeSprintTotalPoints", totalPoints);

        // Agile delivery signals for the active sprint, all read from stored data.
        metrics.put("activeSprintVelocity", getVelocity(activeSprint.getSprintId()));
        metrics.put("activeSprintCapacity", getCapacity(activeSprint.getSprintId()));
        metrics.put("activeSprintWorkload", getWorkload(activeSprint.getSprintId()));
        metrics.put("activeSprintBottlenecks", getBottlenecks(activeSprint.getSprintId()));
        metrics.put("activeSprintCycleTimeDays", averageCycleTimeDays(activeTasks, historiesByTask));
        metrics.put("activeSprintAlarm", sprintAlarmService.currentAlarm(activeSprint));
        return metrics;
    }

    /** Average time from entering IN_PROGRESS to reaching DONE, over the latest done cycle of each task. */
    private Double averageCycleTimeDays(List<Task> tasks, Map<Long, List<TaskStatusHistory>> historiesByTask) {
        List<Double> cycleDays = new ArrayList<>();
        for (Task task : tasks) {
            List<TaskStatusHistory> history = historiesByTask.get(task.getId());
            if (history == null || history.isEmpty()) {
                continue;
            }
            LocalDateTime startedAt = null;
            Double lastCycleHours = null;
            for (TaskStatusHistory entry : history) {
                if (entry.getChangedAt() == null) {
                    continue;
                }
                if (entry.getToStatus() == Task.TaskStatus.IN_PROGRESS) {
                    if (startedAt == null) {
                        startedAt = entry.getChangedAt();
                    }
                } else if (entry.getToStatus() == Task.TaskStatus.DONE) {
                    if (startedAt != null) {
                        lastCycleHours = Duration.between(startedAt, entry.getChangedAt()).toMinutes() / 60.0;
                    }
                    startedAt = null;
                } else {
                    startedAt = null;
                }
            }
            if (lastCycleHours != null) {
                cycleDays.add(lastCycleHours / 24.0);
            }
        }
        if (cycleDays.isEmpty()) {
            return null;
        }
        double average = cycleDays.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        return Math.round(average * 100.0) / 100.0;
    }

    /** Status of a task at the end of a given day, derived from its recorded transitions. */
    private Task.TaskStatus statusOn(Task task, List<TaskStatusHistory> history, LocalDate day) {
        if (history == null || history.isEmpty()) {
            // No transitions were recorded: the task held its current status from statusChangedAt on.
            if (task.getStatusChangedAt() != null && task.getStatusChangedAt().toLocalDate().isAfter(day)) {
                return Task.TaskStatus.TODO;
            }
            return task.getStatus();
        }
        Task.TaskStatus status = history.get(0).getFromStatus() == null
                ? Task.TaskStatus.TODO
                : history.get(0).getFromStatus();
        for (TaskStatusHistory entry : history) {
            if (entry.getChangedAt() == null || entry.getChangedAt().toLocalDate().isAfter(day)) {
                break;
            }
            status = entry.getToStatus();
        }
        return status;
    }

    private Sprint getSprint(Long sprintId) {
        Sprint sprint = sprintRepository.findById(sprintId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sprint not found"));
        authorizationService.requireProjectViewer(sprint.getProject().getId());
        return sprint;
    }

    private BottleneckDTO toBottleneck(Task task, LocalDateTime now) {
        LocalDateTime changedAt = task.getStatusChangedAt() == null ? task.getUpdatedAt() : task.getStatusChangedAt();
        double hours = changedAt == null ? 0.0 : Duration.between(changedAt, now).toMinutes() / 60.0;
        return new BottleneckDTO(task.getId(), task.getTitle(), task.getStatus(), round(hours), reviewThresholdHours);
    }

    private void saveSnapshot(Long sprintId, VelocityDTO velocity, int score) {
        SprintMetricSnapshot snapshot = new SprintMetricSnapshot();
        snapshot.setSprintId(sprintId);
        snapshot.setPlannedPoints(velocity.plannedPoints());
        snapshot.setCompletedPoints(velocity.completedPoints());
        snapshot.setVelocityRatio(velocity.velocityRatio());
        snapshot.setHealthScore(score);
        snapshot.setCreatedAt(LocalDateTime.now());
        snapshotRepository.save(snapshot);
    }

    private double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
