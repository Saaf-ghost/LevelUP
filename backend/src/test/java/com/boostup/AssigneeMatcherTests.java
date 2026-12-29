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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AssigneeMatcherTests {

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
    void suggestionsRankByFreeCapacityAndPastWorkInRequirement() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One", 40);
        JsonNode member = register("member@boostup.com", "Member Two", 40);
        String ownerToken = owner.get("token").asText();
        String memberToken = member.get("token").asText();
        long memberId = member.get("user").get("id").asLong();
        LocalDate today = LocalDate.now();

        long projectId = postJson(ownerToken, "/api/projects", """
                {"name":"Match Project","description":"Test","startDate":"%s","endDate":"%s","status":"IN_PROGRESS"}
                """.formatted(today.minusDays(5), today.plusDays(20))).get("id").asLong();
        mockMvc.perform(post("/api/projects/{id}/members", projectId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"member@boostup.com\"}"))
                .andExpect(status().isOk());

        long reqA = postJson(ownerToken, "/api/projects/" + projectId + "/requirements", """
                {"title":"Checkout","description":"","color":"#e2560e"}
                """).get("id").asLong();
        long reqB = postJson(ownerToken, "/api/projects/" + projectId + "/requirements", """
                {"title":"Reports","description":"","color":"#4f7c12"}
                """).get("id").asLong();

        // The member already works on this requirement and carries 20 open points.
        long existing = postJson(ownerToken, "/api/requirements/" + reqA + "/subtasks", """
                {"title":"Cart totals","description":"","priority":"HIGH","status":"TODO","effortPoints":20,"estimatedHours":8}
                """).get("id").asLong();
        postJson(ownerToken, "/api/tasks/" + existing + "/assign", "{\"assigneeId\":" + memberId + "}");
        // The owner has a smaller open load on another requirement.
        long ownerTask = postJson(ownerToken, "/api/requirements/" + reqB + "/subtasks", """
                {"title":"Export CSV","description":"","priority":"MEDIUM","status":"TODO","effortPoints":5,"estimatedHours":2}
                """).get("id").asLong();
        postJson(ownerToken, "/api/tasks/" + ownerTask + "/assign", "{\"assigneeId\":" + owner.get("user").get("id").asLong() + "}");

        // New task in reqA: member gets the past-work bonus and a full capacity score, so ranks first.
        mockMvc.perform(get("/api/projects/{id}/assignee-suggestions", projectId)
                        .param("requirementId", String.valueOf(reqA))
                        .param("points", "3")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].userId").value(memberId))
                .andExpect(jsonPath("$[0].remainingCapacity").value(20))
                .andExpect(jsonPath("$[0].matchingTasks").value(1))
                .andExpect(jsonPath("$[0].reason").value("Has 20 of 40 SP free. Worked on 1 task in this requirement."))
                .andExpect(jsonPath("$[1].fullName").value("Owner One"))
                .andExpect(jsonPath("$[1].matchingTasks").value(0))
                .andExpect(jsonPath("$[1].reason").value("Has 35 of 40 SP free. No past work in this requirement."));

        // A member cannot suggest for a project they do not belong to.
        JsonNode outsider = register("outsider@boostup.com", "Outsider", 40);
        mockMvc.perform(get("/api/projects/{id}/assignee-suggestions", projectId)
                        .header("Authorization", "Bearer " + outsider.get("token").asText()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/projects/{id}/assignee-suggestions", projectId))
                .andExpect(status().isUnauthorized());

        // The member can read suggestions as a project participant.
        mockMvc.perform(get("/api/projects/{id}/assignee-suggestions", projectId)
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk());
    }

    private JsonNode register(String email, String fullName, int capacity) throws Exception {
        String response = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"password","fullName":"%s","capacityPoints":%d}
                                """.formatted(email, fullName, capacity)))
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
