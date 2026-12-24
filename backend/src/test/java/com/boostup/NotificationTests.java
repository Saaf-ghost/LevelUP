package com.boostup;

import com.boostup.repository.NotificationRepository;
import com.boostup.repository.ProjetRepository;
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

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class NotificationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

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
        notificationRepository.deleteAll();
        projetRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void projectActivityCreatesNotificationsThatOnlyTheRecipientCanRead() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        JsonNode member = register("member@boostup.com", "Member Two");
        String ownerToken = owner.get("token").asText();
        String memberToken = member.get("token").asText();
        long ownerId = owner.get("user").get("id").asLong();
        long memberId = member.get("user").get("id").asLong();

        long projectId = postJson(ownerToken, "/api/projects", """
                {"name":"Notify Project","description":"Test","startDate":"2026-12-01","endDate":"2027-01-31","status":"PLANNED"}
                """).get("id").asLong();

        // Invite the member: PROJECT_INVITED. A second invite must not notify again.
        mockMvc.perform(post("/api/projects/{id}/members", projectId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"member@boostup.com\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/projects/{id}/members", projectId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"member@boostup.com\"}"))
                .andExpect(status().isOk());

        long requirementId = postJson(ownerToken, "/api/projects/" + projectId + "/requirements", """
                {"title":"Login","description":"","color":"#e2560e"}
                """).get("id").asLong();
        long taskId = postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Build form","description":"","priority":"MEDIUM","status":"TODO","effortPoints":3,"estimatedHours":4}
                """).get("id").asLong();

        // Assign to the member: TASK_ASSIGNED.
        postJson(ownerToken, "/api/tasks/" + taskId + "/assign", "{\"assigneeId\":" + memberId + "}");

        // The owner moves the task: TASK_STATUS_CHANGED for the assignee.
        mockMvc.perform(patch("/api/tasks/{id}/status", taskId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"IN_PROGRESS\"}"))
                .andExpect(status().isOk());

        // The owner adds a decision note: DECISION_NOTE_ADDED for the assignee.
        mockMvc.perform(post("/api/tasks/{id}/decision-notes", taskId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"what\":\"Use React Hook Form\",\"why\":\"Less code\"}"))
                .andExpect(status().isOk());

        // The actor gets no notification for their own actions.
        mockMvc.perform(get("/api/notifications").header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0))
                .andExpect(jsonPath("$.notifications.length()").value(0));

        String listJson = mockMvc.perform(get("/api/notifications").header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(4))
                .andExpect(jsonPath("$.notifications.length()").value(4))
                .andExpect(jsonPath("$.notifications[0].type").value("DECISION_NOTE_ADDED"))
                .andExpect(jsonPath("$.notifications[0].projectId").value(projectId))
                .andExpect(jsonPath("$.notifications[0].taskId").value(taskId))
                .andExpect(jsonPath("$.notifications[0].read").value(false))
                .andReturn().getResponse().getContentAsString();

        JsonNode list = objectMapper.readTree(listJson);
        Set<String> types = new HashSet<>();
        list.get("notifications").forEach(item -> types.add(item.get("type").asText()));
        assertEquals(Set.of("TASK_ASSIGNED", "TASK_STATUS_CHANGED", "DECISION_NOTE_ADDED", "PROJECT_INVITED"), types);

        long firstNotificationId = list.get("notifications").get(0).get("id").asLong();

        // Marking one as read lowers the unread count.
        mockMvc.perform(patch("/api/notifications/{id}/read", firstNotificationId)
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.read").value(true));
        mockMvc.perform(get("/api/notifications").header("Authorization", "Bearer " + memberToken))
                .andExpect(jsonPath("$.unreadCount").value(3));

        // The member assigns a second task to the owner: the owner gets TASK_ASSIGNED.
        long secondTaskId = postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Write tests","description":"","priority":"MEDIUM","status":"TODO","effortPoints":2,"estimatedHours":2}
                """).get("id").asLong();
        postJson(memberToken, "/api/tasks/" + secondTaskId + "/assign", "{\"assigneeId\":" + ownerId + "}");

        String ownerList = mockMvc.perform(get("/api/notifications").header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(1))
                .andExpect(jsonPath("$.notifications[0].type").value("TASK_ASSIGNED"))
                .andReturn().getResponse().getContentAsString();
        long ownerNotificationId = objectMapper.readTree(ownerList).get("notifications").get(0).get("id").asLong();

        // The member cannot mark the owner's notification as read.
        mockMvc.perform(patch("/api/notifications/{id}/read", ownerNotificationId)
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isNotFound());

        // Mark-all-read changes only the member's notifications.
        mockMvc.perform(post("/api/notifications/read-all").header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(3));
        mockMvc.perform(get("/api/notifications").header("Authorization", "Bearer " + memberToken))
                .andExpect(jsonPath("$.unreadCount").value(0));
        mockMvc.perform(get("/api/notifications").header("Authorization", "Bearer " + ownerToken))
                .andExpect(jsonPath("$.unreadCount").value(1));

        // Without a token the API rejects the request.
        mockMvc.perform(get("/api/notifications"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void startingAndCompletingASprintNotifiesTheProjectMembers() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        JsonNode member = register("member@boostup.com", "Member Two");
        String ownerToken = owner.get("token").asText();
        String memberToken = member.get("token").asText();

        long projectId = postJson(ownerToken, "/api/projects", """
                {"name":"Sprint Project","description":"Test","startDate":"2026-12-01","endDate":"2027-01-31","status":"PLANNED"}
                """).get("id").asLong();
        mockMvc.perform(post("/api/projects/{id}/members", projectId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"member@boostup.com\"}"))
                .andExpect(status().isOk());

        long requirementId = postJson(ownerToken, "/api/projects/" + projectId + "/requirements", """
                {"title":"Checkout","description":"","color":"#e2560e"}
                """).get("id").asLong();
        long taskId = postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Cart totals","description":"","priority":"MEDIUM","status":"TODO","effortPoints":3,"estimatedHours":4}
                """).get("id").asLong();

        long sprintId = postJson(ownerToken, "/api/projects/" + projectId + "/sprints", """
                {"sprintObjective":"Sprint one","startDate":"2026-12-22","endDate":"2027-01-03","plannedStoryPoints":3,"requirementIds":[%d],"sprintStatus":"ACTIVE"}
                """.formatted(requirementId)).get("sprintId").asLong();

        // The member finishes the task, then the owner completes the sprint.
        mockMvc.perform(patch("/api/tasks/{id}/status", taskId)
                        .header("Authorization", "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DONE\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/sprints/{id}/complete", sprintId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk());

        String memberList = mockMvc.perform(get("/api/notifications").header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(3))
                .andReturn().getResponse().getContentAsString();
        JsonNode notifications = objectMapper.readTree(memberList).get("notifications");
        Set<String> types = new HashSet<>();
        notifications.forEach(item -> types.add(item.get("type").asText()));
        assertEquals(Set.of("PROJECT_INVITED", "SPRINT_ACTIVATED", "SPRINT_COMPLETED"), types);
        assertEquals("Sprint completed", notifications.get(0).get("title").asText());

        // The owner, who performed both actions, has no notifications.
        mockMvc.perform(get("/api/notifications").header("Authorization", "Bearer " + ownerToken))
                .andExpect(jsonPath("$.unreadCount").value(0));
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
