package com.boostup;

import com.boostup.dto.NotificationEventDTO;
import com.boostup.repository.NotificationRepository;
import com.boostup.repository.ProjetRepository;
import com.boostup.repository.SprintAlarmStateRepository;
import com.boostup.repository.SprintBaselineRepository;
import com.boostup.repository.UserRepository;
import com.boostup.service.SprintAlarmService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SprintAlarmTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SprintAlarmService alarmService;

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

    @Autowired
    private RecordingRabbitTemplate broker;

    @TestConfiguration
    static class RecordingBrokerConfig {
        @Bean
        @Primary
        RecordingRabbitTemplate recordingRabbitTemplate(ConnectionFactory connectionFactory) {
            return new RecordingRabbitTemplate(connectionFactory);
        }
    }

    static class RecordingRabbitTemplate extends RabbitTemplate {
        record Sent(String exchange, String routingKey, Object payload) {
        }

        RecordingRabbitTemplate(ConnectionFactory connectionFactory) {
            super(connectionFactory);
        }

        final List<Sent> sent = new ArrayList<>();

        @Override
        public void convertAndSend(String exchange, String routingKey, Object object) throws AmqpException {
            sent.add(new Sent(exchange, routingKey, object));
        }
    }

    @BeforeEach
    void cleanBefore() {
        broker.sent.clear();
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
    void overdueSprintRaisesCriticalAlarmAndNotifiesOncePerLevel() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        JsonNode member = register("member@boostup.com", "Member Two");
        String ownerToken = owner.get("token").asText();
        LocalDate today = LocalDate.now();

        long projectId = postJson(ownerToken, "/api/projects", """
                {"name":"Alarm Project","description":"Test","startDate":"%s","endDate":"%s","status":"IN_PROGRESS"}
                """.formatted(today.minusDays(20), today.plusDays(20))).get("id").asLong();
        mockMvc.perform(post("/api/projects/{id}/members", projectId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"member@boostup.com\"}"))
                .andExpect(status().isOk());

        long requirementId = postJson(ownerToken, "/api/projects/" + projectId + "/requirements", """
                {"title":"Checkout","description":"","color":"#e2560e"}
                """).get("id").asLong();
        postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Cart totals","description":"","priority":"HIGH","status":"TODO","effortPoints":5,"estimatedHours":4}
                """);
        long sprintId = postJson(ownerToken, "/api/projects/" + projectId + "/sprints", """
                {"sprintObjective":"Late sprint","startDate":"%s","endDate":"%s","plannedStoryPoints":5,"requirementIds":[%d],"sprintStatus":"ACTIVE"}
                """.formatted(today.minusDays(5), today.minusDays(1), requirementId)).get("sprintId").asLong();

        mockMvc.perform(get("/api/sprints/{id}/alarm", sprintId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riskLevel").value("CRITICAL"))
                .andExpect(jsonPath("$.reason").value(org.hamcrest.Matchers.containsString("past the end date")));

        broker.sent.clear();
        alarmService.evaluateActiveSprints();
        alarmService.evaluateActiveSprints();

        long alarmEvents = broker.sent.stream()
                .filter(sent -> "boostup.notifications.exchange".equals(sent.exchange()))
                .map(sent -> (NotificationEventDTO) sent.payload())
                .filter(event -> "SPRINT_HEALTH_ALARM".equals(event.getType()))
                .count();
        // Owner and member each get one notification, not one per daily check.
        assertEquals(2, alarmEvents);

        mockMvc.perform(get("/api/sprints/{id}/alarm", sprintId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastNotifiedLevel").value("CRITICAL"))
                .andExpect(jsonPath("$.lastNotifiedAt").isNotEmpty());

        // Metrics expose the current alarm state for the active sprint.
        mockMvc.perform(get("/api/projects/{id}/metrics", projectId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeSprintAlarm.riskLevel").value("CRITICAL"));

        // An outsider cannot read the alarm.
        JsonNode outsider = register("outsider@boostup.com", "Outsider");
        mockMvc.perform(get("/api/sprints/{id}/alarm", sprintId)
                        .header("Authorization", "Bearer " + outsider.get("token").asText()))
                .andExpect(status().isForbidden());
    }

    @Test
    void healthySprintHasNoAlarm() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        String ownerToken = owner.get("token").asText();
        LocalDate today = LocalDate.now();
        long projectId = postJson(ownerToken, "/api/projects", """
                {"name":"Healthy Project","description":"Test","startDate":"%s","endDate":"%s","status":"IN_PROGRESS"}
                """.formatted(today.minusDays(20), today.plusDays(20))).get("id").asLong();
        long requirementId = postJson(ownerToken, "/api/projects/" + projectId + "/requirements", """
                {"title":"Login","description":"","color":"#e2560e"}
                """).get("id").asLong();
        long taskId = postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Build form","description":"","priority":"MEDIUM","status":"TODO","effortPoints":3,"estimatedHours":4}
                """).get("id").asLong();
        long sprintId = postJson(ownerToken, "/api/projects/" + projectId + "/sprints", """
                {"sprintObjective":"Good sprint","startDate":"%s","endDate":"%s","plannedStoryPoints":3,"requirementIds":[%d],"sprintStatus":"ACTIVE"}
                """.formatted(today.minusDays(1), today.plusDays(5), requirementId)).get("sprintId").asLong();
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/api/tasks/{id}/status", taskId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DONE\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/sprints/{id}/alarm", sprintId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riskLevel").value("NONE"));

        broker.sent.clear();
        alarmService.evaluateActiveSprints();
        long alarmEvents = broker.sent.stream()
                .filter(sent -> "boostup.notifications.exchange".equals(sent.exchange()))
                .map(sent -> (NotificationEventDTO) sent.payload())
                .filter(event -> "SPRINT_HEALTH_ALARM".equals(event.getType()))
                .count();
        assertEquals(0, alarmEvents);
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
