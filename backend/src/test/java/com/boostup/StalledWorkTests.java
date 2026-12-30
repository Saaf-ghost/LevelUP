package com.boostup;

import com.boostup.model.Task;
import com.boostup.model.TaskStatusHistory;
import com.boostup.repository.NotificationRepository;
import com.boostup.repository.ProjetRepository;
import com.boostup.repository.SprintAlarmStateRepository;
import com.boostup.repository.SprintBaselineRepository;
import com.boostup.repository.TaskRepository;
import com.boostup.repository.TaskStatusHistoryRepository;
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
import java.time.LocalDateTime;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class StalledWorkTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TaskRepository taskRepository;

    @Autowired
    private TaskStatusHistoryRepository historyRepository;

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
        historyRepository.deleteAll();
        taskRepository.deleteAll();
        alarmStateRepository.deleteAll();
        baselineRepository.deleteAll();
        notificationRepository.deleteAll();
        projetRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void groupsInProgressWorkByPersonAndFlagsStalledTasks() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        JsonNode member = register("member@boostup.com", "Member Two");
        String ownerToken = owner.get("token").asText();
        long memberId = member.get("user").get("id").asLong();
        LocalDate today = LocalDate.now();

        long projectId = postJson(ownerToken, "/api/projects", """
                {"name":"Stalled Project","description":"Test","startDate":"%s","endDate":"%s","status":"IN_PROGRESS"}
                """.formatted(today.minusDays(5), today.plusDays(20))).get("id").asLong();
        mockMvc.perform(post("/api/projects/{id}/members", projectId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"member@boostup.com\"}"))
                .andExpect(status().isOk());

        long requirementId = postJson(ownerToken, "/api/projects/" + projectId + "/requirements", """
                {"title":"Checkout","description":"","color":"#e2560e"}
                """).get("id").asLong();
        long staleTaskId = postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Old blocked task","description":"","priority":"HIGH","status":"TODO","effortPoints":5,"estimatedHours":8}
                """).get("id").asLong();
        long recentTaskId = postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Fresh task","description":"","priority":"MEDIUM","status":"TODO","effortPoints":3,"estimatedHours":4}
                """).get("id").asLong();
        postJson(ownerToken, "/api/tasks/" + staleTaskId + "/assign", "{\"assigneeId\":" + memberId + "}");
        postJson(ownerToken, "/api/tasks/" + recentTaskId + "/assign", "{\"assigneeId\":" + memberId + "}");

        long sprintId = postJson(ownerToken, "/api/projects/" + projectId + "/sprints", """
                {"sprintObjective":"Sprint one","startDate":"%s","endDate":"%s","plannedStoryPoints":8,"requirementIds":[%d],"sprintStatus":"ACTIVE"}
                """.formatted(today.minusDays(2), today.plusDays(5), requirementId)).get("sprintId").asLong();

        for (long taskId : List.of(staleTaskId, recentTaskId)) {
            mockMvc.perform(patch("/api/tasks/{id}/status", taskId)
                            .header("Authorization", "Bearer " + ownerToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":\"IN_PROGRESS\"}"))
                    .andExpect(status().isOk());
        }

        // Make the first task look 72 hours old: no status change and no note since then.
        LocalDateTime threeDaysAgo = LocalDateTime.now().minusHours(72);
        Task staleTask = taskRepository.findById(staleTaskId).orElseThrow();
        staleTask.setStatusChangedAt(threeDaysAgo);
        taskRepository.save(staleTask);
        for (TaskStatusHistory history : historyRepository.findByTaskIdOrderByChangedAtDesc(staleTaskId)) {
            history.setChangedAt(threeDaysAgo);
            historyRepository.save(history);
        }
        // The second task also sits In progress for 72 hours, but its status change is recorded now.
        Task recentTask = taskRepository.findById(recentTaskId).orElseThrow();
        recentTask.setStatusChangedAt(threeDaysAgo);
        taskRepository.save(recentTask);

        mockMvc.perform(get("/api/sprints/{id}/stalled-work", sprintId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.thresholdHours").value(48))
                .andExpect(jsonPath("$.activityThresholdHours").value(24))
                .andExpect(jsonPath("$.totalFlagged").value(2))
                .andExpect(jsonPath("$.totalStalled").value(1))
                .andExpect(jsonPath("$.groups.length()").value(1))
                .andExpect(jsonPath("$.groups[0].assigneeName").value("Member Two"))
                .andExpect(jsonPath("$.groups[0].taskCount").value(2))
                .andExpect(jsonPath("$.groups[0].stalledCount").value(1))
                .andExpect(jsonPath("$.groups[0].tasks[0].title").value("Old blocked task"))
                .andExpect(jsonPath("$.groups[0].tasks[0].stalled").value(true))
                .andExpect(jsonPath("$.groups[0].tasks[0].supportHint").value(org.hamcrest.Matchers.containsString("Offer support")))
                .andExpect(jsonPath("$.groups[0].tasks[1].title").value("Fresh task"))
                .andExpect(jsonPath("$.groups[0].tasks[1].stalled").value(false))
                .andExpect(jsonPath("$.groups[0].tasks[1].supportHint").doesNotExist());

        JsonNode outsider = register("outsider@boostup.com", "Outsider");
        mockMvc.perform(get("/api/sprints/{id}/stalled-work", sprintId)
                        .header("Authorization", "Bearer " + outsider.get("token").asText()))
                .andExpect(status().isForbidden());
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
