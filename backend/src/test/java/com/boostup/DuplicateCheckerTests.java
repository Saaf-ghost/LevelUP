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
class DuplicateCheckerTests {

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
    void findsCloseExistingItemsAndReturnsNothingForUnrelatedTitles() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        String ownerToken = owner.get("token").asText();
        LocalDate today = LocalDate.now();

        long projectId = postJson(ownerToken, "/api/projects", """
                {"name":"Dup Project","description":"Test","startDate":"%s","endDate":"%s","status":"IN_PROGRESS"}
                """.formatted(today.minusDays(5), today.plusDays(20))).get("id").asLong();
        long requirementId = postJson(ownerToken, "/api/projects/" + projectId + "/requirements", """
                {"title":"Payment integration","description":"Connect Stripe checkout to the billing page","color":"#e2560e"}
                """).get("id").asLong();
        long taskId = postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Implement Stripe payment checkout","description":"Add the payment form and card validation","priority":"HIGH","status":"TODO","effortPoints":5,"estimatedHours":8}
                """).get("id").asLong();

        // A near copy of the task title matches the task first.
        mockMvc.perform(get("/api/projects/{id}/duplicates", projectId)
                        .param("title", "Implement Stripe payment checkout flow")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$[0].itemType").value("TASK"))
                .andExpect(jsonPath("$[0].itemId").value(taskId))
                .andExpect(jsonPath("$[0].requirementId").value(requirementId))
                .andExpect(jsonPath("$[0].score").value(org.hamcrest.Matchers.greaterThanOrEqualTo(60)));

        // A copy of the requirement title matches the requirement.
        mockMvc.perform(get("/api/projects/{id}/duplicates", projectId)
                        .param("title", "Payment integration")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].itemType").value("REQUIREMENT"))
                .andExpect(jsonPath("$[0].itemId").value(requirementId))
                .andExpect(jsonPath("$[0].score").value(100));

        // The current task can be excluded when editing it.
        mockMvc.perform(get("/api/projects/{id}/duplicates", projectId)
                        .param("title", "Implement Stripe payment checkout")
                        .param("excludeTaskId", String.valueOf(taskId))
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // An unrelated title gives no warning.
        mockMvc.perform(get("/api/projects/{id}/duplicates", projectId)
                        .param("title", "Change landing page colors")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        JsonNode outsider = register("outsider@boostup.com", "Outsider");
        mockMvc.perform(get("/api/projects/{id}/duplicates", projectId)
                        .param("title", "Payment integration")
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
