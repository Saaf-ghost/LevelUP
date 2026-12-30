package com.boostup.controller;

import com.boostup.dto.SprintPlanDTO;
import com.boostup.service.SprintPlannerService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class SprintPlannerController {

    private final SprintPlannerService sprintPlannerService;

    public SprintPlannerController(SprintPlannerService sprintPlannerService) {
        this.sprintPlannerService = sprintPlannerService;
    }

    @GetMapping("/projects/{projectId}/sprint-plan")
    @PreAuthorize("@projectSecurity.isMember(#projectId)")
    public SprintPlanDTO planSprint(@PathVariable Long projectId) {
        return sprintPlannerService.plan(projectId);
    }
}
