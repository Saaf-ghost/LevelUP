package com.boostup.controller;

import com.boostup.dto.AssigneeSuggestionDTO;
import com.boostup.service.AssigneeMatcherService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
public class AssigneeController {

    private final AssigneeMatcherService assigneeMatcherService;

    public AssigneeController(AssigneeMatcherService assigneeMatcherService) {
        this.assigneeMatcherService = assigneeMatcherService;
    }

    @GetMapping("/projects/{projectId}/assignee-suggestions")
    @PreAuthorize("@projectSecurity.isMember(#projectId)")
    public List<AssigneeSuggestionDTO> suggestAssignees(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long requirementId,
            @RequestParam(required = false, defaultValue = "0") Integer points
    ) {
        return assigneeMatcherService.suggest(projectId, requirementId, points);
    }
}
