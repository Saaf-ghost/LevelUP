package com.boostup.service;

import com.boostup.dto.AssigneeSuggestionDTO;
import com.boostup.model.Projet;
import com.boostup.model.Task;
import com.boostup.model.User;
import com.boostup.repository.ProjetRepository;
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

/** Deterministic top-3 assignee suggestions from capacity, open work and past work in the requirement. */
@Service
public class AssigneeMatcherService {

    private final ProjetRepository projetRepository;
    private final TaskRepository taskRepository;
    private final AuthorizationService authorizationService;

    public AssigneeMatcherService(
            ProjetRepository projetRepository,
            TaskRepository taskRepository,
            AuthorizationService authorizationService
    ) {
        this.projetRepository = projetRepository;
        this.taskRepository = taskRepository;
        this.authorizationService = authorizationService;
    }

    @Transactional(readOnly = true)
    public List<AssigneeSuggestionDTO> suggest(Long projectId, Long requirementId, Integer effortPoints) {
        Projet project = projetRepository.findById(projectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        authorizationService.requireProjectViewer(projectId);
        int points = effortPoints == null || effortPoints < 0 ? 0 : effortPoints;

        Map<Long, User> users = new LinkedHashMap<>();
        if (project.getOwner() != null) {
            users.put(project.getOwner().getId(), project.getOwner());
        }
        if (project.getMembers() != null) {
            project.getMembers().forEach(member -> users.putIfAbsent(member.getId(), member));
        }

        List<Task> projectTasks = taskRepository.findByRequirementProjectIdIn(List.of(projectId));
        List<AssigneeSuggestionDTO> suggestions = new ArrayList<>();
        for (User user : users.values()) {
            int capacity = user.getCapacityPoints() == null ? 0 : user.getCapacityPoints();
            List<Task> openTasks = projectTasks.stream()
                    .filter(task -> task.getStatus() != Task.TaskStatus.DONE)
                    .filter(task -> task.getAssignee() != null && task.getAssignee().getId() == user.getId())
                    .toList();
            int openPoints = openTasks.stream()
                    .mapToInt(task -> task.getEffortPoints() == null ? 0 : task.getEffortPoints())
                    .sum();
            int remaining = capacity - openPoints;

            long matchingTasks = projectTasks.stream()
                    .filter(task -> task.getAssignee() != null && task.getAssignee().getId() == user.getId())
                    .filter(task -> requirementId != null
                            && task.getRequirement() != null
                            && task.getRequirement().getId() == requirementId)
                    .count();

            // Score out of 100: 50 for free capacity share, 40 for past work in this requirement, 10 when the task fits.
            double capacityScore = capacity <= 0
                    ? 0.0
                    : Math.max(0.0, Math.min(1.0, remaining / (double) capacity)) * 50.0;
            double matchScore = Math.min(matchingTasks, 2) * 20.0;
            double fitBonus = remaining >= points ? 10.0 : 0.0;
            int score = (int) Math.round(capacityScore + matchScore + fitBonus);

            StringBuilder reason = new StringBuilder();
            if (capacity <= 0) {
                reason.append("No capacity is set.");
            } else if (remaining <= 0) {
                reason.append("At or over capacity (").append(openPoints).append(" of ").append(capacity).append(" SP assigned).");
            } else {
                reason.append("Has ").append(remaining).append(" of ").append(capacity).append(" SP free.");
                if (points > 0 && remaining < points) {
                    reason.append(" New task needs ").append(points).append(" SP.");
                }
            }
            if (matchingTasks > 0) {
                reason.append(" Worked on ").append(matchingTasks).append(" task")
                        .append(matchingTasks == 1 ? "" : "s").append(" in this requirement.");
            } else {
                reason.append(" No past work in this requirement.");
            }

            suggestions.add(new AssigneeSuggestionDTO(
                    user.getId(),
                    user.getFullName(),
                    user.getEmail(),
                    score,
                    capacity,
                    openPoints,
                    remaining,
                    (int) matchingTasks,
                    reason.toString()
            ));
        }

        suggestions.sort(Comparator
                .comparing(AssigneeSuggestionDTO::score, Comparator.reverseOrder())
                .thenComparing(AssigneeSuggestionDTO::openPoints)
                .thenComparing(AssigneeSuggestionDTO::fullName));
        return suggestions.size() <= 3 ? suggestions : new ArrayList<>(suggestions.subList(0, 3));
    }
}
