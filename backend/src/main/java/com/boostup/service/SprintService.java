package com.boostup.service;

import com.boostup.dto.SprintBaselineDTO;
import com.boostup.dto.SprintRequestDTO;
import com.boostup.model.Notification;
import com.boostup.model.Projet;
import com.boostup.model.Requirement;
import com.boostup.model.Sprint;
import com.boostup.model.SprintBaseline;
import com.boostup.model.Task;
import com.boostup.model.TaskStatusHistory;
import com.boostup.model.User;
import com.boostup.repository.ProjetRepository;
import com.boostup.repository.RequirementRepository;
import com.boostup.repository.SprintAlarmStateRepository;
import com.boostup.repository.SprintBaselineRepository;
import com.boostup.repository.SprintRepository;
import com.boostup.repository.TaskStatusHistoryRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
@Transactional
public class SprintService {

    private final SprintRepository sprintRepository;
    private final ProjetRepository projetRepository;
    private final RequirementRepository requirementRepository;
    private final TaskStatusHistoryRepository taskStatusHistoryRepository;
    private final SprintBaselineRepository baselineRepository;
    private final SprintAlarmStateRepository alarmStateRepository;
    private final AuthorizationService authorizationService;
    private final NotificationService notificationService;

    public SprintService(
            SprintRepository sprintRepository,
            ProjetRepository projetRepository,
            RequirementRepository requirementRepository,
            TaskStatusHistoryRepository taskStatusHistoryRepository,
            SprintBaselineRepository baselineRepository,
            SprintAlarmStateRepository alarmStateRepository,
            AuthorizationService authorizationService,
            NotificationService notificationService
    ) {
        this.sprintRepository = sprintRepository;
        this.projetRepository = projetRepository;
        this.requirementRepository = requirementRepository;
        this.taskStatusHistoryRepository = taskStatusHistoryRepository;
        this.baselineRepository = baselineRepository;
        this.alarmStateRepository = alarmStateRepository;
        this.authorizationService = authorizationService;
        this.notificationService = notificationService;
    }

    public Sprint createSprintForProject(Long projectId, SprintRequestDTO dto) {
        dto.setProjectId(projectId);
        return createSprint(dto);
    }

    public Sprint createSprint(SprintRequestDTO dto) {
        validateSprintRequest(dto);
        Projet project = projetRepository.findById(dto.getProjectId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));

        User actor = authorizationService.requireProjectOwner(project.getId());

        // Planned sprints can be prepared while another sprint runs. Only a second active sprint is blocked.
        if (dto.getSprintStatus() == Sprint.SprintStatus.ACTIVE) {
            requireNoOtherActiveSprint(project.getId(), null);
        }

        Sprint sprint = new Sprint();
        sprint.setObjective(dto.getObjective());
        sprint.setStartDate(dto.getStartDate());
        sprint.setEndDate(dto.getEndDate());
        sprint.setPointsPlanned(dto.getPointsPlanned());
        sprint.setProject(project);
        sprint.setSprintStatus(dto.getSprintStatus());

        Sprint saved = sprintRepository.save(sprint);
        applyRequirements(saved, dto.getRequirementIds());
        if (Boolean.TRUE.equals(saved.getIsActive())) {
            activateSprintScope(saved, actor);
            captureBaseline(saved);
            notifySprintStarted(saved, project, actor);
        }
        return saved;
    }

    public List<Sprint> getAllSprints() {
        User user = authorizationService.currentUser();
        List<Long> projectIds = authorizationService.accessibleProjectIds(user);
        if (projectIds.isEmpty()) {
            return List.of();
        }
        return sprintRepository.findByProjectIdIn(projectIds);
    }

    public List<Sprint> getSprintsByProject(Long projectId) {
        authorizationService.requireProjectViewer(projectId);
        return sprintRepository.findByProjectId(projectId);
    }

    public Sprint getSprintById(Long id) {
        Sprint sprint = sprintRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sprint not found"));
        authorizationService.requireProjectViewer(sprint.getProject().getId());
        return sprint;
    }

    public Sprint updateSprint(Long id, SprintRequestDTO dto) {
        Sprint sprint = getSprintById(id);
        Projet project = sprint.getProject();
        User actor = authorizationService.requireProjectOwner(project.getId());

        // The project is known from the path, so the body does not need to repeat it.
        dto.setProjectId(project.getId());
        validateSprintRequest(dto);

        boolean wasActive = Boolean.TRUE.equals(sprint.getIsActive());
        if (dto.getSprintStatus() == Sprint.SprintStatus.ACTIVE) {
            requireNoOtherActiveSprint(project.getId(), id);
        }

        // Scope is planned before activation. Once a sprint is active its scope stays fixed.
        if (!wasActive) {
            applyRequirements(sprint, dto.getRequirementIds());
        }

        sprint.setObjective(dto.getObjective());
        sprint.setStartDate(dto.getStartDate());
        sprint.setEndDate(dto.getEndDate());
        sprint.setPointsPlanned(dto.getPointsPlanned());
        sprint.setSprintStatus(dto.getSprintStatus());

        Sprint saved = sprintRepository.save(sprint);
        if (saved.getIsActive() && !wasActive) {
            activateSprintScope(saved, actor);
            captureBaseline(saved);
            notifySprintStarted(saved, project, actor);
        }
        return saved;
    }

    public void deleteSprint(Long id) {
        Sprint sprint = getSprintById(id);
        authorizationService.requireProjectOwner(sprint.getProject().getId());
        baselineRepository.findBySprintId(id).ifPresent(baselineRepository::delete);
        alarmStateRepository.deleteBySprintId(id);
        sprintRepository.delete(sprint);
    }

    @Transactional(readOnly = true)
    public SprintBaselineDTO getBaseline(Long sprintId) {
        Sprint sprint = getSprintById(sprintId);
        SprintBaseline baseline = baselineRepository.findBySprintId(sprint.getSprintId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sprint baseline not found"));
        List<Long> requirementIds = baseline.getRequirementIds() == null || baseline.getRequirementIds().isBlank()
                ? List.of()
                : List.of(baseline.getRequirementIds().split(",")).stream()
                        .filter(value -> !value.isBlank())
                        .map(Long::valueOf)
                        .toList();
        return new SprintBaselineDTO(
                baseline.getSprintId(),
                baseline.getProjectId(),
                baseline.getPlannedPoints(),
                baseline.getScopePoints(),
                baseline.getTaskCount(),
                baseline.getRequirementCount(),
                requirementIds,
                baseline.getCapturedAt()
        );
    }

    public Sprint completeSprint(Long id) {
        Sprint sprint = getSprintById(id);
        User actor = authorizationService.requireProjectEditor(sprint.getProject());

        if (sprint.getSprintStatus() != Sprint.SprintStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only an active sprint can be completed");
        }

        // A sprint can close with open work. Unfinished requirements go back to the backlog
        // and their tasks keep the sprint link so velocity and burndown history stay intact.
        long unfinishedTasks = sprint.getTasks().stream()
                .filter(task -> task.getStatus() != Task.TaskStatus.DONE)
                .count();

        sprint.setSprintStatus(Sprint.SprintStatus.DONE);

        for (Requirement requirement : requirementRepository.findBySprintSprintId(id)) {
            requirement.setSprint(null);
            requirement.setStatus(Requirement.RequirementStatus.BACKLOG);
            requirementRepository.save(requirement);
        }

        Sprint saved = sprintRepository.save(sprint);
        Projet project = saved.getProject();
        String message = "\"" + saved.getObjective() + "\" in " + project.getName() + " is complete.";
        if (unfinishedTasks > 0) {
            message += " " + unfinishedTasks + " unfinished task" + (unfinishedTasks == 1 ? " stays" : "s stay")
                    + " in the backlog for the next sprint.";
        }
        notificationService.sendToProjectMembers(
                project,
                actor,
                Notification.NotificationType.SPRINT_COMPLETED,
                null,
                "Sprint completed",
                message
        );
        return saved;
    }

    /** Stores the scope snapshot once, when the sprint first becomes active. */
    private void captureBaseline(Sprint sprint) {
        if (baselineRepository.findBySprintId(sprint.getSprintId()).isPresent()) {
            return;
        }
        List<Requirement> scoped = requirementRepository.findBySprintSprintId(sprint.getSprintId());
        int taskCount = 0;
        int scopePoints = 0;
        for (Requirement requirement : scoped) {
            if (requirement.getSubtasks() == null) {
                continue;
            }
            for (Task task : requirement.getSubtasks()) {
                taskCount++;
                scopePoints += task.getEffortPoints() == null ? 0 : task.getEffortPoints();
            }
        }
        SprintBaseline baseline = new SprintBaseline();
        baseline.setSprintId(sprint.getSprintId());
        baseline.setProjectId(sprint.getProject().getId());
        baseline.setPlannedPoints(sprint.getPointsPlanned() == null ? 0 : sprint.getPointsPlanned());
        baseline.setScopePoints(scopePoints);
        baseline.setTaskCount(taskCount);
        baseline.setRequirementCount(scoped.size());
        baseline.setRequirementIds(scoped.stream().map(Requirement::getId).map(String::valueOf).collect(Collectors.joining(",")));
        baseline.setCapturedAt(LocalDateTime.now());
        baselineRepository.save(baseline);
    }

    private void notifySprintStarted(Sprint sprint, Projet project, User actor) {
        notificationService.sendToProjectMembers(
                project,
                actor,
                Notification.NotificationType.SPRINT_ACTIVATED,
                null,
                "Sprint started",
                "\"" + sprint.getObjective() + "\" started in " + project.getName() + "."
        );
    }

    private void requireNoOtherActiveSprint(Long projectId, Long sprintId) {
        sprintRepository.findByProjectIdAndIsActive(projectId, true)
                .ifPresent(activeSprint -> {
                    if (sprintId == null || activeSprint.getSprintId() != sprintId) {
                        throw new com.boostup.exception.ActiveSprintExistsException("This project already has an active sprint");
                    }
                });
    }

    /** Links the requested backlog requirements to the sprint. Rejects foreign items and items in another active sprint. */
    private void applyRequirements(Sprint sprint, List<Long> requirementIds) {
        if (requirementIds == null || requirementIds.isEmpty()) {
            return;
        }
        Projet project = sprint.getProject();
        for (Long reqId : requirementIds) {
            Requirement req = requirementRepository.findById(reqId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Requirement " + reqId + " not found"));
            if (req.getProject() == null || req.getProject().getId() != project.getId()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Requirement " + reqId + " does not belong to this project");
            }
            Sprint currentSprint = req.getSprint();
            boolean alreadyInThisSprint = currentSprint != null && currentSprint.getSprintId() == sprint.getSprintId();
            if (!alreadyInThisSprint && currentSprint != null && Boolean.TRUE.equals(currentSprint.getIsActive())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Requirement " + reqId + " is in the active sprint and cannot be moved");
            }
            if (!alreadyInThisSprint) {
                req.setSprint(sprint);
                requirementRepository.save(req);
            }
        }
    }

    /** On activation every scoped requirement and its tasks join the sprint in TODO. */
    private void activateSprintScope(Sprint sprint, User actor) {
        List<Requirement> scoped = requirementRepository.findBySprintSprintId(sprint.getSprintId());
        LocalDateTime now = LocalDateTime.now();
        for (Requirement req : scoped) {
            req.setStatus(Requirement.RequirementStatus.TODO);
            if (req.getSubtasks() != null) {
                for (Task task : req.getSubtasks()) {
                    task.setSprint(sprint);
                    if (task.getStatus() != Task.TaskStatus.TODO) {
                        // Record the reopen so the new sprint burndown does not count the task as done on day one.
                        TaskStatusHistory history = new TaskStatusHistory();
                        history.setTask(task);
                        history.setFromStatus(task.getStatus());
                        history.setToStatus(Task.TaskStatus.TODO);
                        history.setChangedAt(now);
                        history.setChangedBy(actor);
                        taskStatusHistoryRepository.save(history);
                        task.setStatus(Task.TaskStatus.TODO);
                        task.setStatusChangedAt(now);
                    }
                }
            }
            requirementRepository.save(req);
        }
    }

    private void validateSprintRequest(SprintRequestDTO dto) {
        if (dto.getProjectId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "projectId is required");
        }
        if (dto.getStartDate() == null || dto.getEndDate() == null || !dto.getStartDate().isBefore(dto.getEndDate())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "startDate must be before endDate");
        }
        if (dto.getPointsPlanned() == null || dto.getPointsPlanned() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "pointsPlanned must be greater than or equal to 0");
        }
        if (dto.getSprintStatus() == null) {
            dto.setSprintStatus(Sprint.SprintStatus.PLANNED);
        }
    }
}
