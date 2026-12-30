package com.boostup.controller;

import com.boostup.dto.DuplicateMatchDTO;
import com.boostup.service.DuplicateCheckService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
public class DuplicateController {

    private final DuplicateCheckService duplicateCheckService;

    public DuplicateController(DuplicateCheckService duplicateCheckService) {
        this.duplicateCheckService = duplicateCheckService;
    }

    @GetMapping("/projects/{projectId}/duplicates")
    @PreAuthorize("@projectSecurity.isMember(#projectId)")
    public List<DuplicateMatchDTO> checkDuplicates(
            @PathVariable Long projectId,
            @RequestParam String title,
            @RequestParam(required = false) String description,
            @RequestParam(required = false) Long excludeTaskId,
            @RequestParam(required = false) Long excludeRequirementId
    ) {
        return duplicateCheckService.check(projectId, title, description, excludeTaskId, excludeRequirementId);
    }
}
