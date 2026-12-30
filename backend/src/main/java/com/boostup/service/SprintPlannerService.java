package com.boostup.service;

import com.boostup.dto.SprintPlanDTO;
import com.boostup.dto.SprintPlanItemDTO;
import com.boostup.model.Projet;
import com.boostup.model.Requirement;
import com.boostup.model.Sprint;
import com.boostup.model.Task;
import com.boostup.model.User;
import com.boostup.repository.ProjetRepository;
import com.boostup.repository.RequirementRepository;
import com.boostup.repository.SprintRepository;
import com.boostup.repository.TaskRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Deterministic draft scope for the next sprint. The user can edit the result before start. */
@Service
public class SprintPlannerService {

    private static final int MIN_SPRINTS_FOR_VELOCITY = 2;

    private final ProjetRepository projetRepository;
    private final SprintRepository sprintRepository;
    private final RequirementRepository requirementRepository;
    private final TaskRepository taskRepository;
    private final AuthorizationService authorizationService;

    public SprintPlannerService(
            ProjetRepository projetRepository,
            SprintRepository sprintRepository,
            RequirementRepository requirementRepository,
            TaskRepository taskRepository,
            AuthorizationService authorizationService
    ) {
        this.projetRepository = projetRepository;
        this.sprintRepository = sprintRepository;
        this.requirementRepository = requirementRepository;
        this.taskRepository = taskRepository;
        this.authorizationService = authorizationService;
    }

    @Transactional(readOnly = true)
    public SprintPlanDTO plan(Long projectId) {
        Projet project = projetRepository.findById(projectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        authorizationService.requireProjectViewer(projectId);

        int teamCapacity = teamCapacity(project);
        List<Integer> completedPoints = new ArrayList<>();
        for (Sprint sprint : sprintRepository.findByProjectId(projectId)) {
            if (sprint.getSprintStatus() != Sprint.SprintStatus.DONE) {
                continue;
            }
            List<Task> sprintTasks = taskRepository.findBySprintSprintId(sprint.getSprintId());
            if (sprintTasks.isEmpty()) {
                continue;
            }
            int completed = sprintTasks.stream()
                    .filter(task -> task.getStatus() == Task.TaskStatus.DONE)
                    .mapToInt(task -> task.getEffortPoints() == null ? 0 : task.getEffortPoints())
                    .sum();
            completedPoints.add(completed);
        }

        boolean coldStart = completedPoints.size() < MIN_SPRINTS_FOR_VELOCITY;
        int targetPoints;
        Integer averageCompletedPoints;
        String source;
        String reason;
        if (coldStart) {
            averageCompletedPoints = completedPoints.isEmpty()
                    ? null
                    : (int) Math.round(completedPoints.stream().mapToInt(Integer::intValue).average().orElse(0));
            targetPoints = teamCapacity;
            source = "CAPACITY";
            reason = "Not enough sprint history yet (need " + MIN_SPRINTS_FOR_VELOCITY
                    + " completed sprints). The draft uses the team capacity of " + teamCapacity + " SP.";
        } else {
            averageCompletedPoints = (int) Math.round(
                    completedPoints.stream().mapToInt(Integer::intValue).average().orElse(0));
            targetPoints = Math.max(1, averageCompletedPoints);
            source = "VELOCITY";
            reason = "Based on an average of " + averageCompletedPoints + " completed points over the last "
                    + completedPoints.size() + " completed sprints.";
        }

        // Backlog requirements with open work, in project order. Fully done requirements are skipped.
        List<Requirement> backlog = requirementRepository.findByProjectId(projectId).stream()
                .filter(requirement -> requirement.getSprint() == null)
                .sorted(Comparator.comparing(Requirement::getId))
                .toList();

        List<SprintPlanItemDTO> items = new ArrayList<>();
        int remaining = targetPoints;
        for (Requirement requirement : backlog) {
            List<Task> tasks = requirement.getSubtasks() == null ? List.of() : requirement.getSubtasks();
            if (tasks.isEmpty()) {
                continue;
            }
            boolean hasOpenWork = tasks.stream().anyMatch(task -> task.getStatus() != Task.TaskStatus.DONE);
            if (!hasOpenWork) {
                continue;
            }
            int points = tasks.stream()
                    .mapToInt(task -> task.getEffortPoints() == null ? 0 : task.getEffortPoints())
                    .sum();
            if (points > remaining) {
                continue;
            }
            items.add(new SprintPlanItemDTO(requirement.getId(), requirement.getTitle(), points, tasks.size()));
            remaining -= points;
        }

        List<Long> requirementIds = items.stream().map(SprintPlanItemDTO::requirementId).toList();
        return new SprintPlanDTO(
                projectId,
                targetPoints,
                source,
                reason,
                coldStart,
                averageCompletedPoints,
                completedPoints.size(),
                teamCapacity,
                requirementIds,
                items
        );
    }

    private int teamCapacity(Projet project) {
        Map<Long, User> users = new LinkedHashMap<>();
        if (project.getOwner() != null) {
            users.put(project.getOwner().getId(), project.getOwner());
        }
        if (project.getMembers() != null) {
            project.getMembers().forEach(member -> users.putIfAbsent(member.getId(), member));
        }
        return users.values().stream()
                .map(User::getCapacityPoints)
                .mapToInt(value -> value == null ? 0 : value)
                .sum();
    }
}
