package com.boostup;

import com.boostup.repository.NotificationRepository;
import com.boostup.repository.ProjetRepository;
import com.boostup.repository.SprintAlarmStateRepository;
import com.boostup.repository.SprintBaselineRepository;
import com.boostup.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ReportUpgradeTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SprintAlarmStateRepository alarmStateRepository;

    @Autowired
    private SprintBaselineRepository baselineRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private ProjetRepository projetRepository;

    @Autowired
    private UserRepository userRepository;

    @BeforeEach
    void cleanBefore() {
        clean();
    }

    @AfterEach
    void cleanAfter() {
        clean();
    }

    private void clean() {
        alarmStateRepository.deleteAll();
        baselineRepository.deleteAll();
        notificationRepository.deleteAll();
        projetRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void projectSummaryShowsEtaOnlyWithTwoSprintsOfHistory() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        String ownerToken = owner.get("token").asText();
        LocalDate today = LocalDate.now();

        long projectId = postJson(ownerToken, "/api/projects", """
                {"name":"ETA Project","description":"Test","startDate":"%s","endDate":"%s","status":"IN_PROGRESS"}
                """.formatted(today.minusDays(60), today.plusDays(60))).get("id").asLong();

        completeSprintWithPoints(ownerToken, projectId, "Sprint A", 4, today.minusDays(40));
        completeSprintWithPoints(ownerToken, projectId, "Sprint B", 6, today.minusDays(25));

        // One open backlog requirement of 5 points remains, so at 5 points per sprint the ETA is one sprint.
        long backlogReq = postJson(ownerToken, "/api/projects/" + projectId + "/requirements", """
                {"title":"Open feature","description":"","color":"#e2560e"}
                """).get("id").asLong();
        postJson(ownerToken, "/api/requirements/" + backlogReq + "/subtasks", """
                {"title":"Open task","description":"","priority":"MEDIUM","status":"TODO","effortPoints":5,"estimatedHours":4}
                """);

        mockMvc.perform(get("/api/projects/{id}/summary/quick", projectId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.averageVelocityPoints").value(5))
                .andExpect(jsonPath("$.completedSprintCount").value(2))
                .andExpect(jsonPath("$.estimatedSprintsRemaining").value(1.0))
                .andExpect(jsonPath("$.estimatedCompletionDate").value(today.plusDays(10).toString()))
                .andExpect(jsonPath("$.etaNote").value(
                        "Based on 5 completed points per sprint over 2 completed sprints, with about 10 days per sprint."));

        // A project without sprint history gets no ETA date.
        long coldProject = postJson(ownerToken, "/api/projects", """
                {"name":"Cold ETA Project","description":"Test","startDate":"%s","endDate":"%s","status":"PLANNED"}
                """.formatted(today, today.plusDays(30))).get("id").asLong();
        mockMvc.perform(get("/api/projects/{id}/summary/quick", coldProject)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estimatedCompletionDate").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.estimatedSprintsRemaining").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.etaNote").value("ETA needs at least 2 completed sprints with tasks."));
    }

    @Test
    void sprintReportComparesTasksWithStoredBaseline() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        String ownerToken = owner.get("token").asText();
        LocalDate today = LocalDate.now();

        long projectId = postJson(ownerToken, "/api/projects", """
                {"name":"Report Project","description":"Test","startDate":"%s","endDate":"%s","status":"IN_PROGRESS"}
                """.formatted(today.minusDays(10), today.plusDays(30))).get("id").asLong();
        long requirementId = postJson(ownerToken, "/api/projects/" + projectId + "/requirements", """
                {"title":"Checkout","description":"","color":"#e2560e"}
                """).get("id").asLong();
        long firstTask = postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"First task","description":"","priority":"HIGH","status":"TODO","effortPoints":3,"estimatedHours":4}
                """).get("id").asLong();
        postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Second task","description":"","priority":"MEDIUM","status":"TODO","effortPoints":2,"estimatedHours":4}
                """);
        long sprintId = postJson(ownerToken, "/api/projects/" + projectId + "/sprints", """
                {"sprintObjective":"Report sprint","startDate":"%s","endDate":"%s","plannedStoryPoints":5,"requirementIds":[%d],"sprintStatus":"ACTIVE"}
                """.formatted(today.minusDays(1), today.plusDays(5), requirementId)).get("sprintId").asLong();

        mockMvc.perform(get("/api/sprints/{id}/baseline", sprintId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plannedPoints").value(5))
                .andExpect(jsonPath("$.scopePoints").value(5))
                .andExpect(jsonPath("$.taskCount").value(2))
                .andExpect(jsonPath("$.requirementCount").value(1));

        mockMvc.perform(patch("/api/tasks/{id}/status", firstTask)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DONE\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/sprints/{id}/report/quick", sprintId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.objective").value("Report sprint"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.plannedPoints").value(5))
                .andExpect(jsonPath("$.scopePoints").value(5))
                .andExpect(jsonPath("$.completedPoints").value(3))
                .andExpect(jsonPath("$.remainingPoints").value(2))
                .andExpect(jsonPath("$.taskCount").value(2))
                .andExpect(jsonPath("$.doneTasks").value(1))
                .andExpect(jsonPath("$.openTasks").value(1))
                .andExpect(jsonPath("$.baselineAvailable").value(true))
                .andExpect(jsonPath("$.baselineScopePoints").value(5))
                .andExpect(jsonPath("$.baselineTaskCount").value(2))
                .andExpect(jsonPath("$.healthScore").isNumber())
                .andExpect(jsonPath("$.unfinishedTasks[0]").value("Second task"))
                .andExpect(jsonPath("$.risks[0]").value("1 task was not finished, with 2 points left open."));

        // Closing an active sprint with open work is allowed and returns the requirement to the backlog.
        mockMvc.perform(patch("/api/sprints/{id}/complete", sprintId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sprintStatus").value("DONE"));
        mockMvc.perform(get("/api/sprints/{id}/report/quick", sprintId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.remainingPoints").value(2))
                .andExpect(jsonPath("$.unfinishedTasks[0]").value("Second task"));

        JsonNode outsider = register("outsider@boostup.com", "Outsider");
        mockMvc.perform(get("/api/sprints/{id}/report/quick", sprintId)
                        .header("Authorization", "Bearer " + outsider.get("token").asText()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/sprints/{id}/report/quick", sprintId))
                .andExpect(status().isUnauthorized());
    }

    private void completeSprintWithPoints(String token, long projectId, String objective, int points, LocalDate start)
            throws Exception {
        long requirementId = postJson(token, "/api/projects/" + projectId + "/requirements", """
                {"title":"%s work","description":"","color":"#e2560e"}
                """.formatted(objective)).get("id").asLong();
        long taskId = postJson(token, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"%s task","description":"","priority":"MEDIUM","status":"TODO","effortPoints":%d,"estimatedHours":4}
                """.formatted(objective, points)).get("id").asLong();
        long sprintId = postJson(token, "/api/projects/" + projectId + "/sprints", """
                {"sprintObjective":"%s","startDate":"%s","endDate":"%s","plannedStoryPoints":%d,"requirementIds":[%d],"sprintStatus":"ACTIVE"}
                """.formatted(objective, start, start.plusDays(9), points, requirementId)).get("sprintId").asLong();
        mockMvc.perform(patch("/api/tasks/{id}/status", taskId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DONE\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/sprints/{id}/complete", sprintId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    private JsonNode register(String email, String fullName) throws Exception {
        String response = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"password","fullName":"%s","capacityPoints":40}
                                """.formatted(email, fullName)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }

    private JsonNode postJson(String token, String url, String body) throws Exception {
        String response = mockMvc.perform(post(url)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }
}
