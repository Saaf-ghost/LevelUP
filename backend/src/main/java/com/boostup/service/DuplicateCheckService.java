package com.boostup.service;

import com.boostup.dto.DuplicateMatchDTO;
import com.boostup.model.Requirement;
import com.boostup.model.Task;
import com.boostup.repository.RequirementRepository;
import com.boostup.repository.TaskRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Finds likely duplicates with normalized word and n-gram similarity. It warns and never blocks. */
@Service
public class DuplicateCheckService {

    private static final double MIN_SCORE = 0.30;
    private static final int MAX_RESULTS = 3;

    private final RequirementRepository requirementRepository;
    private final TaskRepository taskRepository;
    private final AuthorizationService authorizationService;

    public DuplicateCheckService(
            RequirementRepository requirementRepository,
            TaskRepository taskRepository,
            AuthorizationService authorizationService
    ) {
        this.requirementRepository = requirementRepository;
        this.taskRepository = taskRepository;
        this.authorizationService = authorizationService;
    }

    @Transactional(readOnly = true)
    public List<DuplicateMatchDTO> check(
            Long projectId,
            String title,
            String description,
            Long excludeTaskId,
            Long excludeRequirementId
    ) {
        authorizationService.requireProjectViewer(projectId);
        if (title == null || title.isBlank()) {
            return List.of();
        }

        List<DuplicateMatchDTO> matches = new ArrayList<>();
        for (Requirement requirement : requirementRepository.findByProjectId(projectId)) {
            if (excludeRequirementId != null && requirement.getId() == excludeRequirementId) {
                continue;
            }
            double similarity = TextSimilarity.similarity(
                    title, description, requirement.getTitle(), requirement.getDescription());
            if (similarity >= MIN_SCORE) {
                matches.add(new DuplicateMatchDTO(
                        "REQUIREMENT",
                        requirement.getId(),
                        requirement.getTitle(),
                        null,
                        (int) Math.round(similarity * 100)
                ));
            }
        }
        for (Task task : taskRepository.findByRequirementProjectIdIn(List.of(projectId))) {
            if (excludeTaskId != null && task.getId() == excludeTaskId) {
                continue;
            }
            double similarity = TextSimilarity.similarity(
                    title, description, task.getTitle(), task.getDescription());
            if (similarity >= MIN_SCORE) {
                Long requirementId = task.getRequirement() == null ? null : task.getRequirement().getId();
                matches.add(new DuplicateMatchDTO(
                        "TASK",
                        task.getId(),
                        task.getTitle(),
                        requirementId,
                        (int) Math.round(similarity * 100)
                ));
            }
        }

        matches.sort(Comparator
                .comparing(DuplicateMatchDTO::score, Comparator.reverseOrder())
                .thenComparing(DuplicateMatchDTO::title));
        return matches.size() <= MAX_RESULTS ? matches : new ArrayList<>(matches.subList(0, MAX_RESULTS));
    }
}
