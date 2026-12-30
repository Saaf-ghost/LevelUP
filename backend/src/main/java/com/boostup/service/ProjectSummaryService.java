package com.boostup.service;

import com.boostup.dto.BottleneckDTO;
import com.boostup.dto.HealthDTO;
import com.boostup.dto.ProjectSummaryDTO;
import com.boostup.dto.ProjectSummaryJobDTO;
import com.boostup.dto.SummaryCallbackDTO;
import com.boostup.dto.SummaryContentDTO;
import com.boostup.dto.SummaryJobMessageDTO;
import com.boostup.dto.VelocityDTO;
import com.boostup.dto.VelocityTrendDTO;
import com.boostup.dto.WorkloadDTO;
import com.boostup.model.Notification;
import com.boostup.model.ProjectSummary;
import com.boostup.model.Projet;
import com.boostup.model.Requirement;
import com.boostup.model.Sprint;
import com.boostup.model.Task;
import com.boostup.model.User;
import com.boostup.repository.ProjectSummaryRepository;
import com.boostup.repository.ProjetRepository;
import com.boostup.repository.RequirementRepository;
import com.boostup.repository.SprintRepository;
import com.boostup.repository.TaskRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class ProjectSummaryService {

    private static final Logger logger = LoggerFactory.getLogger(ProjectSummaryService.class);

    private final ProjectSummaryRepository summaryRepository;
    private final ProjetRepository projetRepository;
    private final SprintRepository sprintRepository;
    private final TaskRepository taskRepository;
    private final RequirementRepository requirementRepository;
    private final MetricsService metricsService;
    private final AuthorizationService authorizationService;
    private final RabbitTemplate rabbitTemplate;
    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;

    @Value("${app.rabbitmq.exchange:boostup.ai.exchange}")
    private String exchange;

    @Value("${app.rabbitmq.summary.routing-key:summary.job.process}")
    private String routingKey;

    @Value("${app.metrics.review-threshold-hours:48}")
    private int reviewThresholdHours;

    public ProjectSummaryService(
            ProjectSummaryRepository summaryRepository,
            ProjetRepository projetRepository,
            SprintRepository sprintRepository,
            TaskRepository taskRepository,
            RequirementRepository requirementRepository,
            MetricsService metricsService,
            AuthorizationService authorizationService,
            RabbitTemplate rabbitTemplate,
            NotificationService notificationService,
            ObjectMapper objectMapper
    ) {
        this.summaryRepository = summaryRepository;
        this.projetRepository = projetRepository;
        this.sprintRepository = sprintRepository;
        this.taskRepository = taskRepository;
        this.requirementRepository = requirementRepository;
        this.metricsService = metricsService;
        this.authorizationService = authorizationService;
        this.rabbitTemplate = rabbitTemplate;
        this.notificationService = notificationService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public ProjectSummaryDTO getQuickSummary(Long projectId) {
        Projet project = getProject(projectId);
        authorizationService.requireProjectViewer(projectId);
        Snapshot snapshot = loadSnapshot(project);
        return buildQuickSummary(project, snapshot);
    }

    /** Queues an in-depth AI summary. Returns the running job when one already exists for this project. */
    public ProjectSummaryJobDTO submitInDepthSummary(Long projectId) {
        Projet project = getProject(projectId);
        User actor = authorizationService.requireProjectViewer(projectId);

        List<ProjectSummary> inFlight = summaryRepository.findByProjectIdAndStatusInOrderByCreatedAtDescIdDesc(
                projectId,
                List.of(ProjectSummary.SummaryStatus.PENDING, ProjectSummary.SummaryStatus.RUNNING)
        );
        if (!inFlight.isEmpty()) {
            return toJobDTO(inFlight.get(0), null);
        }

        Snapshot snapshot = loadSnapshot(project);
        ProjectSummaryDTO quick = buildQuickSummary(project, snapshot);
        Map<String, Object> facts = buildFacts(snapshot, quick);

        ProjectSummary job = new ProjectSummary();
        job.setJobId(UUID.randomUUID().toString());
        job.setProjectId(projectId);
        job.setStatus(ProjectSummary.SummaryStatus.PENDING);
        job.setRequestedBy(actor);
        job = summaryRepository.save(job);

        try {
            rabbitTemplate.convertAndSend(exchange, routingKey, new SummaryJobMessageDTO(job.getJobId(), projectId, facts));
            logger.info("Published summary job {} for project {}", job.getJobId(), projectId);
        } catch (Exception ex) {
            logger.warn("Summary broker unavailable ({}). Marking job {} failed.", ex.getMessage(), job.getJobId());
            job.setStatus(ProjectSummary.SummaryStatus.FAILED);
            job.setErrorMessage("Summary service is temporarily unavailable. Try again later.");
            summaryRepository.save(job);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Summary service is temporarily unavailable. Try again later.");
        }
        return toJobDTO(job, null);
    }

    @Transactional(readOnly = true)
    public ProjectSummaryJobDTO getSummaryJobStatus(Long projectId, String jobId) {
        authorizationService.requireProjectViewer(projectId);
        ProjectSummary job = summaryRepository.findByJobIdAndProjectId(jobId, projectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Summary job not found"));
        return toJobDTO(job, job.getStatus() == ProjectSummary.SummaryStatus.COMPLETED ? parseContent(job) : null);
    }

    @Transactional(readOnly = true)
    public ProjectSummaryJobDTO getLatestSummary(Long projectId) {
        authorizationService.requireProjectViewer(projectId);
        return summaryRepository
                .findFirstByProjectIdAndStatusOrderByCreatedAtDescIdDesc(projectId, ProjectSummary.SummaryStatus.COMPLETED)
                .map(job -> toJobDTO(job, parseContent(job)))
                .orElse(null);
    }

    @Transactional
    public void handleWorkerCallback(String jobId, SummaryCallbackDTO callback) {
        ProjectSummary job = summaryRepository.findWithLockByJobId(jobId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Summary job not found: " + jobId));

        if (job.getStatus() == ProjectSummary.SummaryStatus.COMPLETED || job.getStatus() == ProjectSummary.SummaryStatus.FAILED) {
            logger.info("Ignoring duplicate summary callback for finished job {}", jobId);
            return;
        }
        if (callback.getProjectId() != null && !callback.getProjectId().equals(job.getProjectId())) {
            logger.warn("Rejecting summary callback for job {}: payload project {} does not match job project {}",
                    jobId, callback.getProjectId(), job.getProjectId());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Callback project does not match the job");
        }

        String incomingStatus = callback.getStatus();
        if ("FAILED".equalsIgnoreCase(incomingStatus)) {
            failJob(job, blankToDefault(callback.getErrorMessage(), "The in-depth summary could not be generated."));
            return;
        }
        if (incomingStatus != null && !incomingStatus.equalsIgnoreCase("COMPLETED")) {
            try {
                job.setStatus(ProjectSummary.SummaryStatus.valueOf(incomingStatus.toUpperCase()));
                summaryRepository.save(job);
            } catch (IllegalArgumentException ex) {
                logger.warn("Unknown summary status: {}", incomingStatus);
            }
            return;
        }

        if (callback.getResult() == null) {
            failJob(job, "The AI service returned an empty summary.");
            return;
        }

        SummaryContentDTO result = sanitize(callback.getResult());
        try {
            job.setContentJson(objectMapper.writeValueAsString(result));
        } catch (Exception ex) {
            logger.error("Failed to store summary content for job {}", jobId, ex);
            failJob(job, "The AI service returned a summary that could not be saved.");
            return;
        }
        job.setStatus(ProjectSummary.SummaryStatus.COMPLETED);
        job.setErrorMessage(null);
        summaryRepository.save(job);

        String projectName = projetRepository.findById(job.getProjectId()).map(Projet::getName).orElse("Project");
        notifyRequester(job, Notification.NotificationType.PROJECT_SUMMARY_READY,
                "Project summary ready",
                "\"" + projectName + "\": " + result.getHeadline());
        logger.info("Stored in-depth summary for job {} (project {})", jobId, job.getProjectId());
    }

    private void failJob(ProjectSummary job, String message) {
        job.setStatus(ProjectSummary.SummaryStatus.FAILED);
        job.setErrorMessage(message);
        summaryRepository.save(job);
        String projectName = projetRepository.findById(job.getProjectId()).map(Projet::getName).orElse("Project");
        notifyRequester(job, Notification.NotificationType.PROJECT_SUMMARY_FAILED,
                "Project summary failed",
                "The in-depth summary for \"" + projectName + "\" could not be generated. Try again.");
    }

    private void notifyRequester(ProjectSummary job, Notification.NotificationType type, String title, String message) {
        Long recipientId = job.getRequestedBy() != null ? job.getRequestedBy().getId() : null;
        if (recipientId == null) {
            recipientId = projetRepository.findById(job.getProjectId())
                    .map(project -> project.getOwner() == null ? null : project.getOwner().getId())
                    .orElse(null);
        }
        notificationService.send(recipientId, null, type, job.getProjectId(), null, title, message);
    }

    private Snapshot loadSnapshot(Projet project) {
        List<Requirement> requirements = requirementRepository.findByProjectId(project.getId());
        List<Task> allTasks = taskRepository.findByRequirementProjectIdIn(List.of(project.getId()));
        Sprint sprint = sprintRepository.findByProjectIdAndIsActive(project.getId(), true).orElse(null);

        Map<String, Object> metrics = metricsService.getProjectMetrics(project.getId());
        HealthDTO health = sprint == null ? null : (HealthDTO) metrics.get("activeSprintHealth");
        VelocityDTO velocity = sprint == null ? null : (VelocityDTO) metrics.get("activeSprintVelocity");
        List<WorkloadDTO> workload = sprint == null ? List.of() : castList(metrics.get("activeSprintWorkload"));
        List<BottleneckDTO> bottlenecks = sprint == null ? List.of() : castList(metrics.get("activeSprintBottlenecks"));
        Double cycleTimeDays = sprint == null ? null : (Double) metrics.get("activeSprintCycleTimeDays");
        List<VelocityTrendDTO> velocityTrend = castList(metrics.get("velocityPatterns"));

        int totalTasks = allTasks.size();
        int doneTasks = (int) allTasks.stream().filter(task -> task.getStatus() == Task.TaskStatus.DONE).count();
        int inProgressTasks = (int) allTasks.stream().filter(task -> task.getStatus() == Task.TaskStatus.IN_PROGRESS).count();
        int todoTasks = (int) allTasks.stream().filter(task -> task.getStatus() == Task.TaskStatus.TODO).count();
        int totalPoints = sumPoints(allTasks, false);
        int donePoints = sumPoints(allTasks, true);
        int completionPct = totalPoints > 0 ? percent(donePoints, totalPoints) : percent(doneTasks, totalTasks);

        int requirementsTotal = requirements.size();
        int requirementsDone = (int) requirements.stream()
                .filter(requirement -> requirement.getSubtasks() != null
                        && !requirement.getSubtasks().isEmpty()
                        && requirement.getSubtasks().stream().allMatch(task -> task.getStatus() == Task.TaskStatus.DONE))
                .count();

        int totalDays = 0;
        int daysLeft = 0;
        int overdueDays = 0;
        int timeUsedPct = 0;
        int sprintCompletionPct = 0;
        int sprintRemainingPoints = 0;
        int unassignedSprintTasks = 0;
        if (sprint != null) {
            LocalDate today = LocalDate.now();
            LocalDate start = sprint.getStartDate() == null ? today : sprint.getStartDate();
            LocalDate end = sprint.getEndDate() == null || sprint.getEndDate().isBefore(start) ? start : sprint.getEndDate();
            totalDays = (int) Math.max(1, ChronoUnit.DAYS.between(start, end) + 1);
            long rawDaysLeft = ChronoUnit.DAYS.between(today, end) + 1;
            daysLeft = rawDaysLeft > 0 ? (int) rawDaysLeft : 0;
            overdueDays = today.isAfter(end) ? (int) ChronoUnit.DAYS.between(end, today) : 0;
            timeUsedPct = (int) Math.round(Math.min(100, Math.max(0, ((totalDays - daysLeft) / (double) totalDays) * 100.0)));

            List<Task> activeTasks = taskRepository.findBySprintSprintId(sprint.getSprintId());
            int planned = sprint.getPointsPlanned() == null ? 0 : sprint.getPointsPlanned();
            int completed = velocity == null || velocity.completedPoints() == null ? 0 : velocity.completedPoints();
            long activeDone = activeTasks.stream().filter(task -> task.getStatus() == Task.TaskStatus.DONE).count();
            sprintCompletionPct = planned > 0 ? percent(completed, planned) : percent((int) activeDone, activeTasks.size());
            sprintRemainingPoints = activeTasks.stream()
                    .filter(task -> task.getStatus() != Task.TaskStatus.DONE)
                    .mapToInt(task -> task.getEffortPoints() == null ? 0 : task.getEffortPoints())
                    .sum();
            unassignedSprintTasks = (int) activeTasks.stream()
                    .filter(task -> task.getStatus() != Task.TaskStatus.DONE && task.getAssignee() == null)
                    .count();
        }

        LocalDateTime weekAgo = LocalDateTime.now().minusDays(7);
        int completedLast7Days = (int) allTasks.stream()
                .filter(task -> task.getStatus() == Task.TaskStatus.DONE)
                .filter(task -> task.getStatusChangedAt() != null && task.getStatusChangedAt().isAfter(weekAgo))
                .count();

        // ETA uses finished sprints that had tasks, so the average comes from real deliveries.
        List<Integer> completedHistory = new ArrayList<>();
        List<Integer> sprintLengths = new ArrayList<>();
        for (Sprint finished : sprintRepository.findByProjectId(project.getId())) {
            if (finished.getSprintStatus() != Sprint.SprintStatus.DONE) {
                continue;
            }
            List<Task> finishedTasks = taskRepository.findBySprintSprintId(finished.getSprintId());
            if (finishedTasks.isEmpty()) {
                continue;
            }
            completedHistory.add(sumPoints(finishedTasks, true));
            if (finished.getStartDate() != null && finished.getEndDate() != null) {
                sprintLengths.add((int) Math.max(1, ChronoUnit.DAYS.between(finished.getStartDate(), finished.getEndDate()) + 1));
            }
        }
        int completedSprintCount = completedHistory.size();
        Integer averageVelocityPoints = completedSprintCount == 0
                ? null
                : (int) Math.round(completedHistory.stream().mapToInt(Integer::intValue).average().orElse(0));
        double averageSprintDays = sprintLengths.isEmpty()
                ? 14.0
                : sprintLengths.stream().mapToInt(Integer::intValue).average().orElse(14.0);
        Double estimatedSprintsRemaining = null;
        LocalDate estimatedCompletionDate = null;
        String etaNote;
        int remainingProjectPoints = totalPoints - donePoints;
        if (completedSprintCount < 2) {
            etaNote = "ETA needs at least 2 completed sprints with tasks.";
        } else if (remainingProjectPoints <= 0) {
            etaNote = "All tracked story points are done.";
        } else if (averageVelocityPoints == null || averageVelocityPoints <= 0) {
            etaNote = "Recent sprints completed no points. ETA is not available.";
        } else {
            double sprintsRemaining = remainingProjectPoints / (double) averageVelocityPoints;
            estimatedSprintsRemaining = Math.round(sprintsRemaining * 10.0) / 10.0;
            long daysNeeded = (long) Math.ceil(sprintsRemaining * averageSprintDays);
            estimatedCompletionDate = LocalDate.now().plusDays(daysNeeded);
            etaNote = "Based on " + averageVelocityPoints + " completed points per sprint over "
                    + completedSprintCount + " completed sprints, with about "
                    + Math.round(averageSprintDays) + " days per sprint.";
        }

        return new Snapshot(
                project, requirements, allTasks, sprint, health, velocity, workload, bottlenecks,
                cycleTimeDays, velocityTrend,
                totalTasks, doneTasks, inProgressTasks, todoTasks,
                totalPoints, donePoints, completionPct,
                requirementsTotal, requirementsDone,
                totalDays, daysLeft, overdueDays, timeUsedPct,
                sprintCompletionPct, sprintRemainingPoints, unassignedSprintTasks,
                completedLast7Days,
                estimatedSprintsRemaining, estimatedCompletionDate, averageVelocityPoints,
                completedSprintCount, etaNote
        );
    }

    private ProjectSummaryDTO buildQuickSummary(Projet project, Snapshot snapshot) {
        int plannedPoints = snapshot.velocity == null || snapshot.velocity.plannedPoints() == null
                ? (snapshot.activeSprint == null ? 0 : valueOrZero(snapshot.activeSprint.getPointsPlanned()))
                : snapshot.velocity.plannedPoints();
        int completedPoints = snapshot.velocity == null || snapshot.velocity.completedPoints() == null
                ? 0
                : snapshot.velocity.completedPoints();
        long backlogRequirements = snapshot.requirements.stream()
                .filter(requirement -> requirement.getSprint() == null)
                .count();

        String overallStatus;
        if (snapshot.activeSprint == null) {
            overallStatus = "NO_ACTIVE_SPRINT";
        } else if (snapshot.health != null) {
            overallStatus = switch (snapshot.health.statusLabel()) {
                case "HEALTHY" -> "ON_TRACK";
                case "CRITICAL" -> "OFF_TRACK";
                default -> "AT_RISK";
            };
        } else {
            overallStatus = "AT_RISK";
        }
        if (snapshot.overdueDays > 0 && snapshot.sprintRemainingPoints > 0 && "ON_TRACK".equals(overallStatus)) {
            overallStatus = "AT_RISK";
        }

        List<String> highlights = new ArrayList<>();
        List<String> risks = new ArrayList<>();
        List<String> recommendations = new ArrayList<>();

        if (snapshot.activeSprint != null) {
            if (snapshot.health != null) {
                highlights.add("Sprint health score is " + snapshot.health.score() + "/100 (" + snapshot.health.statusLabel() + ").");
            }
            if (plannedPoints > 0) {
                highlights.add(completedPoints + " of " + plannedPoints + " sprint points are done (" + snapshot.sprintCompletionPct + "%).");
            }
            if (snapshot.completedLast7Days > 0) {
                highlights.add(snapshot.completedLast7Days + " task" + plural(snapshot.completedLast7Days) + " completed in the last 7 days.");
            }
            long activeTaskCount = snapshot.allTasks.stream()
                    .filter(task -> task.getSprint() != null
                            && task.getSprint().getSprintId() == snapshot.activeSprint.getSprintId())
                    .count();
            if (snapshot.bottlenecks.isEmpty() && activeTaskCount > 0) {
                highlights.add("No task sits In progress longer than the " + reviewThresholdHours + "h review threshold.");
            }
            boolean overCapacity = snapshot.workload.stream().anyMatch(WorkloadDTO::overCapacity);
            if (!snapshot.workload.isEmpty() && !overCapacity) {
                highlights.add("All project members are within their story point capacity.");
            }
            if (snapshot.overdueDays == 0 && snapshot.daysLeft > 0 && plannedPoints > 0
                    && snapshot.sprintCompletionPct >= snapshot.timeUsedPct + 10) {
                highlights.add("The sprint is ahead of schedule: " + snapshot.sprintCompletionPct
                        + "% of points are done with " + snapshot.timeUsedPct + "% of the time used.");
            }

            if (snapshot.overdueDays > 0 && snapshot.sprintRemainingPoints > 0) {
                risks.add("The sprint is " + snapshot.overdueDays + " day" + plural(snapshot.overdueDays)
                        + " past its end date with " + snapshot.sprintRemainingPoints + " point" + plural(snapshot.sprintRemainingPoints) + " still open.");
            } else if (plannedPoints > 0 && snapshot.sprintCompletionPct + 10 < snapshot.timeUsedPct) {
                risks.add("The sprint is behind schedule: " + snapshot.sprintCompletionPct
                        + "% of points are done and " + snapshot.timeUsedPct + "% of the time is used.");
            }
            if (snapshot.overdueDays == 0 && snapshot.daysLeft > 0 && snapshot.daysLeft <= 3 && snapshot.sprintRemainingPoints > 0) {
                risks.add("The sprint ends in " + snapshot.daysLeft + " day" + plural(snapshot.daysLeft)
                        + " with " + snapshot.sprintRemainingPoints + " point" + plural(snapshot.sprintRemainingPoints) + " still open.");
            }
            if (!snapshot.bottlenecks.isEmpty()) {
                String titles = snapshot.bottlenecks.stream()
                        .limit(3)
                        .map(BottleneckDTO::title)
                        .collect(Collectors.joining("', '"));
                risks.add(snapshot.bottlenecks.size() + " task" + plural(snapshot.bottlenecks.size())
                        + (snapshot.bottlenecks.size() == 1 ? " is" : " are")
                        + " In progress longer than " + reviewThresholdHours + "h: '" + titles + "'.");
            }
            snapshot.workload.stream()
                    .filter(WorkloadDTO::overCapacity)
                    .limit(3)
                    .forEach(member -> risks.add(member.fullName() + " is over capacity (" + member.assignedPoints()
                            + " of " + member.capacityPoints() + " SP assigned)."));
            if (snapshot.unassignedSprintTasks > 0) {
                risks.add(snapshot.unassignedSprintTasks + " open sprint task" + plural(snapshot.unassignedSprintTasks)
                        + (snapshot.unassignedSprintTasks == 1 ? " has" : " have") + " no assignee.");
            }
            if (plannedPoints == 0 && snapshot.totalTasks > 0) {
                risks.add("The sprint has no planned points, so progress cannot be compared with a plan.");
            }

            boolean behind = snapshot.overdueDays > 0
                    || (plannedPoints > 0 && snapshot.sprintCompletionPct + 10 < snapshot.timeUsedPct)
                    || (snapshot.daysLeft > 0 && snapshot.daysLeft <= 3 && snapshot.sprintRemainingPoints > 0);
            if (behind) {
                recommendations.add("Reduce or move low-priority scope to protect the sprint end date.");
            }
            if (!snapshot.bottlenecks.isEmpty()) {
                recommendations.add("Review the long-running In progress tasks and remove their blockers.");
            }
            if (overCapacity) {
                recommendations.add("Rebalance work from overloaded members or lower the sprint scope.");
            }
            if (snapshot.unassignedSprintTasks > 0) {
                recommendations.add("Assign the open sprint tasks to clear owners.");
            }
            if ("ON_TRACK".equals(overallStatus) && risks.isEmpty()) {
                recommendations.add("Keep the current pace and check the board daily.");
            }
            if (recommendations.isEmpty()) {
                recommendations.add("Keep tasks moving across the board and update statuses every day.");
            }
        } else {
            if (snapshot.totalTasks > 0 && snapshot.doneTasks == snapshot.totalTasks) {
                highlights.add("All " + snapshot.totalTasks + " task" + plural(snapshot.totalTasks) + " in the project are done.");
            } else if (snapshot.doneTasks > 0) {
                highlights.add(snapshot.doneTasks + " of " + snapshot.totalTasks + " tasks are done across the project.");
            }
            if (snapshot.requirementsTotal > 0) {
                highlights.add(snapshot.requirementsTotal + " requirement" + plural(snapshot.requirementsTotal) + " tracked in the project.");
            }

            if (snapshot.totalTasks == 0 && snapshot.requirementsTotal == 0) {
                recommendations.add("Add requirements and tasks in the Backlog tab, then start a sprint.");
            } else {
                if (snapshot.totalTasks > snapshot.doneTasks) {
                    risks.add("No active sprint is running, so unfinished work is not moving through the board.");
                }
                if (backlogRequirements > 0) {
                    risks.add(backlogRequirements + " requirement" + plural((int) backlogRequirements)
                            + (backlogRequirements == 1 ? " waits" : " wait") + " in the backlog without a sprint.");
                }
                if (snapshot.inProgressTasks > 0) {
                    risks.add(snapshot.inProgressTasks + " task" + plural(snapshot.inProgressTasks)
                            + (snapshot.inProgressTasks == 1 ? " is" : " are") + " In progress without an active sprint.");
                }
                recommendations.add("Start a sprint from the Backlog tab so work has a goal and a health score.");
                if (backlogRequirements > 0) {
                    recommendations.add("Move the most important backlog requirements into the next sprint.");
                }
                if (snapshot.inProgressTasks > 0) {
                    recommendations.add("Move In progress tasks back to To do until a sprint is active.");
                }
            }
        }

        List<String> topHighlights = limit(highlights, 5);
        List<String> topRisks = limit(risks, 5);
        List<String> topRecommendations = limit(recommendations, 5);

        String headline;
        if ("NO_ACTIVE_SPRINT".equals(overallStatus)) {
            if (snapshot.totalTasks == 0) {
                headline = "No active sprint and no tasks yet.";
            } else if (snapshot.doneTasks == snapshot.totalTasks) {
                headline = "No active sprint. All " + snapshot.totalTasks + " task" + plural(snapshot.totalTasks) + " are done.";
            } else {
                headline = "No active sprint. " + snapshot.doneTasks + " of " + snapshot.totalTasks + " tasks are done across the project.";
            }
        } else if (snapshot.overdueDays > 0 && snapshot.sprintRemainingPoints > 0) {
            headline = "Off track: " + snapshot.overdueDays + " day" + plural(snapshot.overdueDays)
                    + " past the end date with " + snapshot.sprintRemainingPoints + " point" + plural(snapshot.sprintRemainingPoints) + " still open.";
        } else if (plannedPoints > 0) {
            String prefix = switch (overallStatus) {
                case "ON_TRACK" -> "On track";
                case "AT_RISK" -> "At risk";
                default -> "Off track";
            };
            headline = prefix + ": " + snapshot.sprintCompletionPct + "% of sprint points are done with "
                    + snapshot.timeUsedPct + "% of the sprint time used.";
        } else {
            String prefix = switch (overallStatus) {
                case "ON_TRACK" -> "On track";
                case "AT_RISK" -> "At risk";
                default -> "Off track";
            };
            headline = prefix + ": sprint health is "
                    + (snapshot.health == null ? "not scored" : snapshot.health.score() + "/100") + ".";
        }

        StringBuilder summary = new StringBuilder();
        if (snapshot.activeSprint != null) {
            summary.append(project.getName()).append(" has an active sprint \"")
                    .append(snapshot.activeSprint.getObjective()).append("\". ");
            if (snapshot.health != null) {
                summary.append("Sprint health is ").append(snapshot.health.score())
                        .append("/100 (").append(snapshot.health.statusLabel()).append("). ");
            }
            if (plannedPoints > 0) {
                summary.append(completedPoints).append(" of ").append(plannedPoints)
                        .append(" sprint points are done (").append(snapshot.sprintCompletionPct)
                        .append("%) with ").append(snapshot.timeUsedPct).append("% of the sprint time used. ");
            }
            summary.append("Across the project, ").append(snapshot.doneTasks).append(" of ")
                    .append(snapshot.totalTasks).append(" tasks are done.");
        } else {
            summary.append(project.getName()).append(" has no active sprint. ");
            if (snapshot.totalTasks > 0) {
                summary.append(snapshot.doneTasks).append(" of ").append(snapshot.totalTasks)
                        .append(" tasks are done (").append(snapshot.completionPct).append("%) across the project.");
            } else {
                summary.append("No tasks exist in the project yet.");
            }
            if (backlogRequirements > 0) {
                summary.append(" ").append(backlogRequirements).append(" requirement")
                        .append(plural((int) backlogRequirements))
                        .append(backlogRequirements == 1 ? " is" : " are").append(" in the backlog.");
            }
        }
        if (!topRisks.isEmpty()) {
            summary.append(" ").append(topRisks.size()).append(" risk").append(plural(topRisks.size()))
                    .append(topRisks.size() == 1 ? " needs" : " need").append(" attention.");
        }

        return new ProjectSummaryDTO(
                project.getId(),
                project.getName(),
                LocalDateTime.now(),
                overallStatus,
                snapshot.health == null ? null : snapshot.health.score(),
                snapshot.health == null ? null : snapshot.health.statusLabel(),
                headline,
                summary.toString().trim(),
                snapshot.totalTasks,
                snapshot.doneTasks,
                snapshot.inProgressTasks,
                snapshot.todoTasks,
                snapshot.totalPoints,
                snapshot.donePoints,
                snapshot.completionPct,
                snapshot.requirementsTotal,
                snapshot.requirementsDone,
                snapshot.activeSprint == null ? null : snapshot.totalDays,
                snapshot.activeSprint == null ? null : snapshot.daysLeft,
                snapshot.activeSprint == null ? null : snapshot.overdueDays,
                topHighlights,
                topRisks,
                topRecommendations,
                snapshot.estimatedSprintsRemaining,
                snapshot.estimatedCompletionDate,
                snapshot.averageVelocityPoints,
                snapshot.completedSprintCount,
                snapshot.etaNote
        );
    }

    private Map<String, Object> buildFacts(Snapshot snapshot, ProjectSummaryDTO quick) {
        Projet project = snapshot.project;
        Map<String, Object> facts = new LinkedHashMap<>();

        Map<String, Object> projectInfo = new LinkedHashMap<>();
        projectInfo.put("name", project.getName());
        projectInfo.put("description", project.getDescription());
        projectInfo.put("status", project.getStatus() == null ? null : project.getStatus().name());
        projectInfo.put("startDate", project.getStartDate() == null ? null : project.getStartDate().toString());
        projectInfo.put("endDate", project.getEndDate() == null ? null : project.getEndDate().toString());
        if (project.getEndDate() != null) {
            projectInfo.put("daysUntilEndDate", ChronoUnit.DAYS.between(LocalDate.now(), project.getEndDate()));
        }
        Map<Long, User> usersById = new LinkedHashMap<>();
        if (project.getOwner() != null) {
            usersById.put(project.getOwner().getId(), project.getOwner());
        }
        if (project.getMembers() != null) {
            project.getMembers().forEach(member -> usersById.putIfAbsent(member.getId(), member));
        }
        List<Map<String, Object>> members = new ArrayList<>();
        for (User member : usersById.values()) {
            Map<String, Object> memberInfo = new LinkedHashMap<>();
            memberInfo.put("name", member.getFullName());
            memberInfo.put("capacityPoints", member.getCapacityPoints());
            members.add(memberInfo);
        }
        projectInfo.put("members", members);
        facts.put("project", projectInfo);

        Map<String, Object> delivery = new LinkedHashMap<>();
        delivery.put("requirementsTotal", snapshot.requirementsTotal);
        delivery.put("requirementsDone", snapshot.requirementsDone);
        delivery.put("tasksTotal", snapshot.totalTasks);
        delivery.put("tasksTodo", snapshot.todoTasks);
        delivery.put("tasksInProgress", snapshot.inProgressTasks);
        delivery.put("tasksDone", snapshot.doneTasks);
        delivery.put("pointsTotal", snapshot.totalPoints);
        delivery.put("pointsDone", snapshot.donePoints);
        delivery.put("completionPercent", snapshot.completionPct);
        delivery.put("tasksCompletedLast7Days", snapshot.completedLast7Days);
        delivery.put("recentTaskChanges", recentTaskChanges(snapshot.allTasks));
        facts.put("delivery", delivery);

        Map<String, Object> sprintInfo = new LinkedHashMap<>();
        if (snapshot.activeSprint != null) {
            Sprint sprint = snapshot.activeSprint;
            sprintInfo.put("objective", sprint.getObjective());
            sprintInfo.put("startDate", sprint.getStartDate() == null ? null : sprint.getStartDate().toString());
            sprintInfo.put("endDate", sprint.getEndDate() == null ? null : sprint.getEndDate().toString());
            sprintInfo.put("totalDays", snapshot.totalDays);
            sprintInfo.put("daysLeft", snapshot.daysLeft);
            sprintInfo.put("overdueDays", snapshot.overdueDays);
            sprintInfo.put("timeUsedPercent", snapshot.timeUsedPct);
            sprintInfo.put("plannedPoints", snapshot.velocity == null ? sprint.getPointsPlanned() : snapshot.velocity.plannedPoints());
            sprintInfo.put("completedPoints", snapshot.velocity == null ? null : snapshot.velocity.completedPoints());
            sprintInfo.put("completionPercent", snapshot.sprintCompletionPct);
            sprintInfo.put("remainingPoints", snapshot.sprintRemainingPoints);
            sprintInfo.put("unassignedOpenTasks", snapshot.unassignedSprintTasks);
            sprintInfo.put("cycleTimeDays", snapshot.cycleTimeDays);
            if (snapshot.health != null) {
                Map<String, Object> health = new LinkedHashMap<>();
                health.put("score", snapshot.health.score());
                health.put("label", snapshot.health.statusLabel());
                if (snapshot.health.components() != null) {
                    Map<String, Object> components = new LinkedHashMap<>();
                    components.put("velocityScore", snapshot.health.components().velocity());
                    components.put("workloadBalanceScore", snapshot.health.components().workloadBalance());
                    components.put("timingScore", snapshot.health.components().timing());
                    health.put("components", components);
                }
                health.put("explanation", snapshot.health.explanation());
                sprintInfo.put("health", health);
            }
            List<Map<String, Object>> workload = new ArrayList<>();
            for (WorkloadDTO member : snapshot.workload) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", member.fullName());
                item.put("assignedPoints", member.assignedPoints());
                item.put("completedPoints", member.completedPoints());
                item.put("remainingPoints", member.remainingPoints());
                item.put("capacityPoints", member.capacityPoints());
                item.put("loadRatio", member.loadRatio());
                item.put("overCapacity", member.overCapacity());
                workload.add(item);
            }
            sprintInfo.put("workload", workload);
            List<Map<String, Object>> bottlenecks = new ArrayList<>();
            for (BottleneckDTO bottleneck : snapshot.bottlenecks) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("title", bottleneck.title());
                item.put("hoursInProgress", bottleneck.hoursInCurrentStatus());
                item.put("thresholdHours", bottleneck.thresholdHours());
                bottlenecks.add(item);
            }
            sprintInfo.put("bottlenecks", bottlenecks);
            List<Map<String, Object>> recentSprints = new ArrayList<>();
            for (VelocityTrendDTO trend : snapshot.velocityTrend) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("objective", trend.sprintName());
                item.put("endDate", trend.endDate() == null ? null : trend.endDate().toString());
                item.put("plannedPoints", trend.plannedPoints());
                item.put("completedPoints", trend.completedPoints());
                recentSprints.add(item);
            }
            sprintInfo.put("recentSprints", recentSprints);
        }
        facts.put("activeSprint", snapshot.activeSprint == null ? null : sprintInfo);

        List<Map<String, Object>> requirements = new ArrayList<>();
        for (Requirement requirement : snapshot.requirements.stream().limit(20).toList()) {
            List<Task> tasks = requirement.getSubtasks() == null ? List.of() : requirement.getSubtasks();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("title", requirement.getTitle());
            item.put("status", requirement.getStatus() == null ? null : requirement.getStatus().name());
            item.put("inSprint", requirement.getSprint() != null);
            item.put("tasksTotal", tasks.size());
            item.put("tasksDone", tasks.stream().filter(task -> task.getStatus() == Task.TaskStatus.DONE).count());
            item.put("points", sumPoints(tasks, false));
            requirements.add(item);
        }
        facts.put("requirements", requirements);

        Map<String, Object> quickAssessment = new LinkedHashMap<>();
        quickAssessment.put("overallStatus", quick.overallStatus());
        quickAssessment.put("headline", quick.headline());
        quickAssessment.put("highlights", quick.highlights());
        quickAssessment.put("risks", quick.risks());
        quickAssessment.put("recommendations", quick.recommendations());
        facts.put("quickAssessment", quickAssessment);
        return facts;
    }

    private List<Map<String, Object>> recentTaskChanges(List<Task> tasks) {
        List<Map<String, Object>> changes = new ArrayList<>();
        tasks.stream()
                .filter(task -> task.getUpdatedAt() != null)
                .sorted(Comparator.comparing(Task::getUpdatedAt).reversed())
                .limit(12)
                .forEach(task -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("title", task.getTitle());
                    item.put("status", task.getStatus() == null ? null : task.getStatus().name());
                    item.put("priority", task.getPriority() == null ? null : task.getPriority().name());
                    item.put("assignee", task.getAssignee() == null ? "Unassigned" : task.getAssignee().getFullName());
                    item.put("points", task.getEffortPoints() == null ? 0 : task.getEffortPoints());
                    item.put("updatedAt", task.getUpdatedAt().toString());
                    changes.add(item);
                });
        return changes;
    }

    private ProjectSummaryJobDTO toJobDTO(ProjectSummary job, SummaryContentDTO result) {
        String message = switch (job.getStatus()) {
            case PENDING -> "Summary queued";
            case RUNNING -> "AI is analyzing the project";
            case COMPLETED -> "Summary ready";
            case FAILED -> blankToDefault(job.getErrorMessage(), "Summary failed");
        };
        return new ProjectSummaryJobDTO(
                job.getJobId(),
                job.getProjectId(),
                job.getStatus(),
                message,
                job.getStatus() == ProjectSummary.SummaryStatus.COMPLETED ? result : null,
                job.getCreatedAt()
        );
    }

    private SummaryContentDTO parseContent(ProjectSummary job) {
        if (job.getContentJson() == null || job.getContentJson().isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(job.getContentJson(), SummaryContentDTO.class);
        } catch (Exception ex) {
            logger.warn("Could not read stored summary content for job {}: {}", job.getJobId(), ex.getMessage());
            return null;
        }
    }

    private SummaryContentDTO sanitize(SummaryContentDTO content) {
        SummaryContentDTO clean = new SummaryContentDTO();
        clean.setHeadline(blankToDefault(content.getHeadline(), "In-depth summary is ready"));
        clean.setOverallStatus(blankToDefault(content.getOverallStatus(), "NO_ACTIVE_SPRINT"));
        clean.setOverview(blankToDefault(content.getOverview(), ""));
        clean.setHealthAssessment(blankToDefault(content.getHealthAssessment(), ""));
        clean.setProgressAssessment(blankToDefault(content.getProgressAssessment(), ""));
        clean.setRisks(safeList(content.getRisks()));
        clean.setRecommendations(safeList(content.getRecommendations()));
        return clean;
    }

    private List<String> safeList(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim)
                .limit(5)
                .toList();
    }

    private Projet getProject(Long projectId) {
        return projetRepository.findById(projectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
    }

    private int sumPoints(List<Task> tasks, boolean doneOnly) {
        return tasks.stream()
                .filter(task -> !doneOnly || task.getStatus() == Task.TaskStatus.DONE)
                .mapToInt(task -> task.getEffortPoints() == null ? 0 : task.getEffortPoints())
                .sum();
    }

    private int percent(int part, int whole) {
        return whole <= 0 ? 0 : (int) Math.round((part * 100.0) / whole);
    }

    private int valueOrZero(Integer value) {
        return value == null ? 0 : value;
    }

    private String plural(int count) {
        return count == 1 ? "" : "s";
    }

    private String blankToDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private List<String> limit(List<String> values, int max) {
        return values.size() <= max ? values : new ArrayList<>(values.subList(0, max));
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> castList(Object value) {
        return value instanceof List<?> ? (List<T>) value : List.of();
    }

    private record Snapshot(
            Projet project,
            List<Requirement> requirements,
            List<Task> allTasks,
            Sprint activeSprint,
            HealthDTO health,
            VelocityDTO velocity,
            List<WorkloadDTO> workload,
            List<BottleneckDTO> bottlenecks,
            Double cycleTimeDays,
            List<VelocityTrendDTO> velocityTrend,
            int totalTasks,
            int doneTasks,
            int inProgressTasks,
            int todoTasks,
            int totalPoints,
            int donePoints,
            int completionPct,
            int requirementsTotal,
            int requirementsDone,
            int totalDays,
            int daysLeft,
            int overdueDays,
            int timeUsedPct,
            int sprintCompletionPct,
            int sprintRemainingPoints,
            int unassignedSprintTasks,
            int completedLast7Days,
            Double estimatedSprintsRemaining,
            LocalDate estimatedCompletionDate,
            Integer averageVelocityPoints,
            int completedSprintCount,
            String etaNote
    ) {
    }
}
