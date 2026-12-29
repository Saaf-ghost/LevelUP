package com.boostup.service;

import com.boostup.dto.HealthDTO;
import com.boostup.dto.SprintAlarmDTO;
import com.boostup.model.Notification;
import com.boostup.model.Projet;
import com.boostup.model.Sprint;
import com.boostup.model.SprintAlarmState;
import com.boostup.model.Task;
import com.boostup.repository.SprintAlarmStateRepository;
import com.boostup.repository.SprintRepository;
import com.boostup.repository.TaskRepository;
import com.boostup.service.factory.MetricCalculatorFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** Rule-based checks that point at sprints which need attention. */
@Service
public class SprintAlarmService {

    private static final Logger logger = LoggerFactory.getLogger(SprintAlarmService.class);

    private final SprintRepository sprintRepository;
    private final TaskRepository taskRepository;
    private final MetricFormulaCalculator calculator;
    private final SprintAlarmStateRepository alarmStateRepository;
    private final NotificationService notificationService;
    private final AuthorizationService authorizationService;

    public SprintAlarmService(
            SprintRepository sprintRepository,
            TaskRepository taskRepository,
            MetricFormulaCalculator calculator,
            SprintAlarmStateRepository alarmStateRepository,
            NotificationService notificationService,
            AuthorizationService authorizationService
    ) {
        this.sprintRepository = sprintRepository;
        this.taskRepository = taskRepository;
        this.calculator = calculator;
        this.alarmStateRepository = alarmStateRepository;
        this.notificationService = notificationService;
        this.authorizationService = authorizationService;
    }

    /** Daily check over every active sprint. Each risk level notifies the team one time. */
    @Transactional
    public void evaluateActiveSprints() {
        List<Sprint> activeSprints = sprintRepository.findByIsActiveTrue();
        for (Sprint sprint : activeSprints) {
            SprintRisk risk = evaluate(sprint);
            SprintAlarmState state = alarmStateRepository.findBySprintId(sprint.getSprintId())
                    .orElseGet(() -> newAlarmState(sprint));
            state.setRiskLevel(risk.level().name());
            state.setScore(risk.score());
            state.setReason(risk.reason());
            state.setEvaluatedAt(LocalDateTime.now());

            boolean shouldNotify = risk.level() != RiskLevel.NONE
                    && !risk.level().name().equals(state.getLastNotifiedLevel());
            if (shouldNotify) {
                Projet project = sprint.getProject();
                notificationService.sendToProjectMembers(
                        project,
                        null,
                        Notification.NotificationType.SPRINT_HEALTH_ALARM,
                        null,
                        "Sprint health alarm: " + risk.level().name().replace('_', ' '),
                        "\"" + sprint.getObjective() + "\" in " + project.getName() + ": " + risk.reason()
                                + " Review the board or reduce scope."
                );
                state.setLastNotifiedLevel(risk.level().name());
                state.setLastNotifiedAt(LocalDateTime.now());
            } else if (risk.level() == RiskLevel.NONE) {
                // Clear the marker so a later risk rise can notify again.
                state.setLastNotifiedLevel(null);
            }
            alarmStateRepository.save(state);
            logger.info("Sprint health check: sprint {} ({}) is {} - {}",
                    sprint.getSprintId(), sprint.getObjective(), risk.level(), risk.reason());
        }
    }

    @Transactional(readOnly = true)
    public SprintAlarmDTO getAlarm(Long sprintId) {
        Sprint sprint = sprintRepository.findById(sprintId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sprint not found"));
        authorizationService.requireProjectViewer(sprint.getProject().getId());
        SprintRisk risk = evaluate(sprint);
        SprintAlarmState state = alarmStateRepository.findBySprintId(sprintId).orElse(null);
        return toDTO(sprintId, risk, state);
    }

    /** Current alarm state without an auth check, for the metrics payload. */
    @Transactional(readOnly = true)
    public SprintAlarmDTO currentAlarm(Sprint sprint) {
        SprintRisk risk = evaluate(sprint);
        SprintAlarmState state = alarmStateRepository.findBySprintId(sprint.getSprintId()).orElse(null);
        return toDTO(sprint.getSprintId(), risk, state);
    }

    private SprintAlarmState newAlarmState(Sprint sprint) {
        SprintAlarmState state = new SprintAlarmState();
        state.setSprintId(sprint.getSprintId());
        state.setProjectId(sprint.getProject().getId());
        return state;
    }

    private SprintAlarmDTO toDTO(Long sprintId, SprintRisk risk, SprintAlarmState state) {
        return new SprintAlarmDTO(
                sprintId,
                risk.level().name(),
                risk.score(),
                risk.reason(),
                state == null ? null : state.getLastNotifiedLevel(),
                state == null ? null : state.getLastNotifiedAt(),
                state == null ? null : state.getEvaluatedAt()
        );
    }

    public enum RiskLevel { NONE, AT_RISK, CRITICAL }

    public record SprintRisk(RiskLevel level, int score, String reason) {
    }

    public SprintRisk evaluate(Sprint sprint) {
        List<Task> tasks = taskRepository.findBySprintSprintId(sprint.getSprintId());
        HealthDTO health = (HealthDTO) MetricCalculatorFactory.getCalculator("health")
                .calculate(sprint, tasks, calculator);
        int score = health.score();

        int planned = sprint.getPointsPlanned() == null ? 0 : sprint.getPointsPlanned();
        int completed = tasks.stream()
                .filter(task -> task.getStatus() == Task.TaskStatus.DONE)
                .mapToInt(task -> task.getEffortPoints() == null ? 0 : task.getEffortPoints())
                .sum();
        int remaining = tasks.stream()
                .filter(task -> task.getStatus() != Task.TaskStatus.DONE)
                .mapToInt(task -> task.getEffortPoints() == null ? 0 : task.getEffortPoints())
                .sum();

        LocalDate today = LocalDate.now();
        LocalDate start = sprint.getStartDate() == null ? today : sprint.getStartDate();
        LocalDate end = sprint.getEndDate() == null ? today : sprint.getEndDate();
        long totalDays = Math.max(1, ChronoUnit.DAYS.between(start, end) + 1);
        long rawDaysLeft = ChronoUnit.DAYS.between(today, end) + 1;
        long daysLeft = Math.max(0, rawDaysLeft);
        long overdueDays = today.isAfter(end) ? ChronoUnit.DAYS.between(end, today) : 0;
        int completionPct = planned > 0 ? (int) Math.round((completed * 100.0) / planned) : 0;
        int timeUsedPct = (int) Math.round(Math.min(100, Math.max(0, ((totalDays - daysLeft) / (double) totalDays) * 100.0)));

        StringBuilder reason = new StringBuilder();
        reason.append("Health score ").append(score).append("/100");

        RiskLevel level;
        if (overdueDays > 0 && remaining > 0) {
            level = RiskLevel.CRITICAL;
            reason.append("; ").append(overdueDays).append(" day").append(overdueDays == 1 ? "" : "s")
                    .append(" past the end date with ").append(remaining).append(" point")
                    .append(remaining == 1 ? "" : "s").append(" still open");
        } else if (score < 50) {
            level = RiskLevel.CRITICAL;
            reason.append("; remaining work is high against the sprint timing and capacity");
        } else if (score < 80) {
            level = RiskLevel.AT_RISK;
            reason.append("; load or timing is drifting from the plan");
        } else if (planned > 0 && completionPct + 10 < timeUsedPct) {
            level = RiskLevel.AT_RISK;
            reason.append("; ").append(completionPct).append("% of points are done with ")
                    .append(timeUsedPct).append("% of the time used");
        } else {
            level = RiskLevel.NONE;
            reason.append("; sprint is on track");
        }

        if (daysLeft > 0 && daysLeft <= 3 && remaining > 0 && level == RiskLevel.NONE) {
            level = RiskLevel.AT_RISK;
            reason.append("; the sprint ends in ").append(daysLeft).append(" day")
                    .append(daysLeft == 1 ? "" : "s").append(" with ").append(remaining)
                    .append(" point").append(remaining == 1 ? "" : "s").append(" still open");
        }

        reason.append(".");
        return new SprintRisk(level, score, reason.toString());
    }
}
