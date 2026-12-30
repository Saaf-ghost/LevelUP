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
class SprintPlannerTests {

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
    void usesAverageCompletedPointsWhenTwoSprintsHaveHistory() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        String ownerToken = owner.get("token").asText();
        LocalDate today = LocalDate.now();

        long projectId = postJson(ownerToken, "/api/projects", """
                {"name":"Plan Project","description":"Test","startDate":"%s","endDate":"%s","status":"IN_PROGRESS"}
                """.formatted(today.minusDays(60), today.plusDays(60))).get("id").asLong();

        completeSprintWithPoints(ownerToken, projectId, "Sprint A", 5, today.minusDays(40));
        completeSprintWithPoints(ownerToken, projectId, "Sprint B", 9, today.minusDays(25));

        // Two average 7 points, so the greedy draft takes 3 + 4 = 7 and leaves the 5-point item.
        long r1 = createRequirementWithTask(ownerToken, projectId, "Requirement A", 3);
        long r2 = createRequirementWithTask(ownerToken, projectId, "Requirement B", 4);
        long r3 = createRequirementWithTask(ownerToken, projectId, "Requirement C", 5);

        mockMvc.perform(get("/api/projects/{id}/sprint-plan", projectId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("VELOCITY"))
                .andExpect(jsonPath("$.coldStart").value(false))
                .andExpect(jsonPath("$.targetPoints").value(7))
                .andExpect(jsonPath("$.averageCompletedPoints").value(7))
                .andExpect(jsonPath("$.completedSprintCount").value(2))
                .andExpect(jsonPath("$.reason").value("Based on an average of 7 completed points over the last 2 completed sprints."))
                .andExpect(jsonPath("$.requirementIds.length()").value(2))
                .andExpect(jsonPath("$.requirementIds[0]").value(r1))
                .andExpect(jsonPath("$.requirementIds[1]").value(r2))
                .andExpect(jsonPath("$.items[0].title").value("Requirement A"))
                .andExpect(jsonPath("$.items[1].title").value("Requirement B"));

        // A member can read the draft; an outsider cannot.
        JsonNode outsider = register("outsider@boostup.com", "Outsider");
        mockMvc.perform(get("/api/projects/{id}/sprint-plan", projectId)
                        .header("Authorization", "Bearer " + outsider.get("token").asText()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/projects/{id}/sprint-plan", projectId))
                .andExpect(status().isUnauthorized());
        // Silence the unused local warning: the 5-point requirement is intentionally left out.
        org.junit.jupiter.api.Assertions.assertTrue(r3 > r2);
    }

    @Test
    void coldStartFallsBackToTeamCapacity() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        String ownerToken = owner.get("token").asText();
        LocalDate today = LocalDate.now();
        long projectId = postJson(ownerToken, "/api/projects", """
                {"name":"Cold Project","description":"Test","startDate":"%s","endDate":"%s","status":"IN_PROGRESS"}
                """.formatted(today.minusDays(5), today.plusDays(30))).get("id").asLong();
        long r1 = createRequirementWithTask(ownerToken, projectId, "First feature", 5);

        mockMvc.perform(get("/api/projects/{id}/sprint-plan", projectId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("CAPACITY"))
                .andExpect(jsonPath("$.coldStart").value(true))
                .andExpect(jsonPath("$.targetPoints").value(40))
                .andExpect(jsonPath("$.teamCapacityPoints").value(40))
                .andExpect(jsonPath("$.completedSprintCount").value(0))
                .andExpect(jsonPath("$.reason").value(
                        "Not enough sprint history yet (need 2 completed sprints). The draft uses the team capacity of 40 SP."))
                .andExpect(jsonPath("$.requirementIds[0]").value(r1));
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
                """.formatted(objective, start, start.plusDays(10), points, requirementId)).get("sprintId").asLong();
        mockMvc.perform(patch("/api/tasks/{id}/status", taskId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DONE\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/sprints/{id}/complete", sprintId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    private long createRequirementWithTask(String token, long projectId, String title, int points) throws Exception {
        long requirementId = postJson(token, "/api/projects/" + projectId + "/requirements", """
                {"title":"%s","description":"","color":"#e2560e"}
                """.formatted(title)).get("id").asLong();
        postJson(token, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"%s task","description":"","priority":"MEDIUM","status":"TODO","effortPoints":%d,"estimatedHours":4}
                """.formatted(title, points));
        return requirementId;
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
