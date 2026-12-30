package com.boostup.controller;

import com.boostup.dto.ProjectSummaryDTO;
import com.boostup.dto.ProjectSummaryJobDTO;
import com.boostup.dto.SprintReportDTO;
import com.boostup.dto.SummaryCallbackDTO;
import com.boostup.service.ProjectSummaryService;
import com.boostup.service.SprintReportService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@RestController
@RequestMapping("/api")
public class ProjectSummaryController {

    private static final Logger logger = LoggerFactory.getLogger(ProjectSummaryController.class);
    private static final String CALLBACK_TOKEN_HEADER = "X-AI-Callback-Token";

    private final ProjectSummaryService summaryService;
    private final SprintReportService sprintReportService;
    private final String callbackToken;

    public ProjectSummaryController(
            ProjectSummaryService summaryService,
            SprintReportService sprintReportService,
            @Value("${app.ai.callback-token:}") String callbackToken
    ) {
        this.summaryService = summaryService;
        this.sprintReportService = sprintReportService;
        this.callbackToken = callbackToken == null ? "" : callbackToken.trim();
    }

    @GetMapping("/projects/{projectId}/summary/quick")
    @PreAuthorize("@projectSecurity.isMember(#projectId)")
    public ProjectSummaryDTO getQuickSummary(@PathVariable Long projectId) {
        return summaryService.getQuickSummary(projectId);
    }

    @PostMapping("/projects/{projectId}/summary")
    @PreAuthorize("@projectSecurity.isMember(#projectId)")
    public ResponseEntity<ProjectSummaryJobDTO> generateInDepthSummary(@PathVariable Long projectId) {
        return ResponseEntity.accepted().body(summaryService.submitInDepthSummary(projectId));
    }

    @GetMapping("/projects/{projectId}/summary/latest")
    @PreAuthorize("@projectSecurity.isMember(#projectId)")
    public ResponseEntity<ProjectSummaryJobDTO> getLatestSummary(@PathVariable Long projectId) {
        ProjectSummaryJobDTO latest = summaryService.getLatestSummary(projectId);
        return latest == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(latest);
    }

    @GetMapping("/projects/{projectId}/summary/jobs/{jobId}")
    @PreAuthorize("@projectSecurity.isMember(#projectId)")
    public ProjectSummaryJobDTO getSummaryJob(@PathVariable Long projectId, @PathVariable String jobId) {
        return summaryService.getSummaryJobStatus(projectId, jobId);
    }

    @GetMapping("/sprints/{sprintId}/report/quick")
    @PreAuthorize("@projectSecurity.isSprintMember(#sprintId)")
    public SprintReportDTO getSprintReport(@PathVariable Long sprintId) {
        return sprintReportService.getQuickReport(sprintId);
    }

    @PostMapping("/v1/summaries/{jobId}/callback")
    public ResponseEntity<Void> receiveWorkerCallback(
            @PathVariable String jobId,
            @RequestHeader(value = CALLBACK_TOKEN_HEADER, required = false) String token,
            @RequestBody SummaryCallbackDTO payload
    ) {
        verifyCallbackToken(token);
        summaryService.handleWorkerCallback(jobId, payload);
        return ResponseEntity.ok().build();
    }

    private void verifyCallbackToken(String providedToken) {
        if (callbackToken.isBlank()) {
            logger.error("Rejecting summary worker callback: app.ai.callback-token is not configured");
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI callback is not configured");
        }
        if (providedToken == null
                || !MessageDigest.isEqual(
                        callbackToken.getBytes(StandardCharsets.UTF_8),
                        providedToken.getBytes(StandardCharsets.UTF_8))) {
            logger.warn("Rejecting summary worker callback with an invalid token");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid callback token");
        }
    }
}
