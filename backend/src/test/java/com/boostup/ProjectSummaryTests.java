package com.boostup;

import com.boostup.dto.NotificationEventDTO;
import com.boostup.dto.SummaryJobMessageDTO;
import com.boostup.model.ProjectSummary;
import com.boostup.repository.NotificationRepository;
import com.boostup.repository.ProjectSummaryRepository;
import com.boostup.repository.ProjetRepository;
import com.boostup.repository.UserRepository;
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
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ProjectSummaryTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ProjectSummaryRepository summaryRepository;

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

    /** Test double for RabbitTemplate: records published messages and can simulate a broker outage. */
    static class RecordingRabbitTemplate extends RabbitTemplate {
        record Sent(String exchange, String routingKey, Object payload) {
        }

        RecordingRabbitTemplate(ConnectionFactory connectionFactory) {
            super(connectionFactory);
        }

        final List<Sent> sent = new ArrayList<>();
        boolean failPublish = false;

        @Override
        public void convertAndSend(String exchange, String routingKey, Object object) throws AmqpException {
            if (failPublish) {
                throw new AmqpException("broker down");
            }
            sent.add(new Sent(exchange, routingKey, object));
        }
    }

    @BeforeEach
    void cleanBefore() {
        broker.sent.clear();
        broker.failPublish = false;
        clean();
    }

    @AfterEach
    void cleanAfter() {
        clean();
    }

    private void clean() {
        summaryRepository.deleteAll();
        notificationRepository.deleteAll();
        projetRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void quickSummaryReportsProgressHealthAndAccess() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        JsonNode outsider = register("outsider@boostup.com", "Outsider");
        String ownerToken = owner.get("token").asText();
        String outsiderToken = outsider.get("token").asText();
        LocalDate today = LocalDate.now();

        long projectId = postJson(ownerToken, "/api/projects", """
                {"name":"Summary Project","description":"Test","startDate":"%s","endDate":"%s","status":"IN_PROGRESS"}
                """.formatted(today.minusDays(30), today.plusDays(60))).get("id").asLong();
        long requirementId = postJson(ownerToken, "/api/projects/" + projectId + "/requirements", """
                {"title":"Checkout","description":"","color":"#e2560e"}
                """).get("id").asLong();
        long task1 = postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Cart totals","description":"","priority":"HIGH","status":"TODO","effortPoints":5,"estimatedHours":4}
                """).get("id").asLong();
        long task2 = postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Payment form","description":"","priority":"MEDIUM","status":"TODO","effortPoints":3,"estimatedHours":4}
                """).get("id").asLong();
        postJson(ownerToken, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Receipt","description":"","priority":"LOW","status":"TODO","effortPoints":2,"estimatedHours":2}
                """);
        postJson(ownerToken, "/api/projects/" + projectId + "/sprints", """
                {"sprintObjective":"Sprint one","startDate":"%s","endDate":"%s","plannedStoryPoints":10,"requirementIds":[%d],"sprintStatus":"ACTIVE"}
                """.formatted(today.minusDays(2), today.plusDays(5), requirementId));

        mockMvc.perform(patch("/api/tasks/{id}/status", task1)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DONE\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/tasks/{id}/status", task2)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"IN_PROGRESS\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/projects/{id}/summary/quick", projectId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projectName").value("Summary Project"))
                .andExpect(jsonPath("$.overallStatus").value("ON_TRACK"))
                .andExpect(jsonPath("$.healthScore").value(80))
                .andExpect(jsonPath("$.healthLabel").value("HEALTHY"))
                .andExpect(jsonPath("$.totalTasks").value(3))
                .andExpect(jsonPath("$.doneTasks").value(1))
                .andExpect(jsonPath("$.inProgressTasks").value(1))
                .andExpect(jsonPath("$.todoTasks").value(1))
                .andExpect(jsonPath("$.totalPoints").value(10))
                .andExpect(jsonPath("$.donePoints").value(5))
                .andExpect(jsonPath("$.completionPct").value(50))
                .andExpect(jsonPath("$.requirementsTotal").value(1))
                .andExpect(jsonPath("$.headline").isNotEmpty())
                .andExpect(jsonPath("$.summary").isNotEmpty())
                .andExpect(jsonPath("$.risks[0]").value("2 open sprint tasks have no assignee."))
                .andExpect(jsonPath("$.highlights.length()").isNotEmpty())
                .andExpect(jsonPath("$.recommendations[0]").value("Assign the open sprint tasks to clear owners."));

        mockMvc.perform(get("/api/projects/{id}/summary/quick", projectId)
                        .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/projects/{id}/summary/quick", projectId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void inDepthSummaryRunsThroughQueueAndCallback() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        String ownerToken = owner.get("token").asText();
        long ownerId = owner.get("user").get("id").asLong();
        long projectId = createProjectWithActiveSprint(ownerToken, LocalDate.now());
        broker.sent.clear();

        String startBody = mockMvc.perform(post("/api/projects/{id}/summary", projectId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.jobId").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String jobId = objectMapper.readTree(startBody).get("jobId").asText();

        List<RecordingRabbitTemplate.Sent> jobMessages = broker.sent.stream()
                .filter(sent -> "boostup.ai.exchange".equals(sent.exchange()) && "summary.job.process".equals(sent.routingKey()))
                .toList();
        assertEquals(1, jobMessages.size());
        SummaryJobMessageDTO message = (SummaryJobMessageDTO) jobMessages.get(0).payload();
        assertEquals(jobId, message.jobId());
        assertEquals(projectId, message.projectId());
        assertNotNull(message.facts().get("project"));
        assertNotNull(message.facts().get("delivery"));
        assertNotNull(message.facts().get("activeSprint"));

        // A second request reuses the in-flight job instead of queueing another one.
        mockMvc.perform(post("/api/projects/{id}/summary", projectId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobId").value(jobId));

        // The worker needs the callback token.
        mockMvc.perform(post("/api/v1/summaries/{jobId}/callback", jobId)
                        .header("X-AI-Callback-Token", "wrong-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobId\":\"" + jobId + "\",\"projectId\":" + projectId + ",\"status\":\"RUNNING\"}"))
                .andExpect(status().isUnauthorized());

        callback(jobId, "{\"jobId\":\"" + jobId + "\",\"projectId\":" + projectId + ",\"status\":\"RUNNING\"}")
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/projects/{id}/summary/jobs/{jobId}", projectId, jobId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RUNNING"));

        String completed = """
                {"jobId":"%s","projectId":%d,"status":"COMPLETED","result":{
                  "headline":"Sprint is healthy",
                  "overallStatus":"ON_TRACK",
                  "overview":"The project is on track.",
                  "healthAssessment":"Health is strong.",
                  "progressAssessment":"Tasks move as planned.",
                  "risks":[],
                  "recommendations":["Keep the pace."]
                }}
                """.formatted(jobId, projectId);
        callback(jobId, completed).andExpect(status().isOk());

        mockMvc.perform(get("/api/projects/{id}/summary/jobs/{jobId}", projectId, jobId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.result.headline").value("Sprint is healthy"))
                .andExpect(jsonPath("$.result.overallStatus").value("ON_TRACK"))
                .andExpect(jsonPath("$.result.overview").value("The project is on track."))
                .andExpect(jsonPath("$.result.recommendations[0]").value("Keep the pace."));

        mockMvc.perform(get("/api/projects/{id}/summary/latest", projectId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.headline").value("Sprint is healthy"));

        // A duplicate callback is ignored and the stored summary stays as it was.
        callback(jobId, completed).andExpect(status().isOk());

        List<RecordingRabbitTemplate.Sent> notifications = broker.sent.stream()
                .filter(sent -> "boostup.notifications.exchange".equals(sent.exchange()))
                .toList();
        assertEquals(1, notifications.size());
        NotificationEventDTO event = (NotificationEventDTO) notifications.get(0).payload();
        assertEquals("PROJECT_SUMMARY_READY", event.getType());
        assertEquals(ownerId, event.getRecipientId());
        assertEquals(projectId, event.getProjectId());

        JsonNode outsider = register("outsider@boostup.com", "Outsider");
        String outsiderToken = outsider.get("token").asText();
        mockMvc.perform(get("/api/projects/{id}/summary/jobs/{jobId}", projectId, jobId)
                        .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/projects/{id}/summary", projectId)
                        .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void failedPublishLeavesNoPendingJobAndReturnsUnavailable() throws Exception {
        JsonNode owner = register("owner@boostup.com", "Owner One");
        String ownerToken = owner.get("token").asText();
        long projectId = createProjectWithActiveSprint(ownerToken, LocalDate.now());
        broker.failPublish = true;

        mockMvc.perform(post("/api/projects/{id}/summary", projectId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isServiceUnavailable());

        assertEquals(0, summaryRepository.findByProjectIdAndStatusInOrderByCreatedAtDescIdDesc(
                projectId,
                List.of(ProjectSummary.SummaryStatus.PENDING, ProjectSummary.SummaryStatus.RUNNING)
        ).size());
        mockMvc.perform(get("/api/projects/{id}/summary/latest", projectId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isNoContent());
    }

    private ResultActions callback(String jobId, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/summaries/{jobId}/callback", jobId)
                .header("X-AI-Callback-Token", "test-ai-callback-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private long createProjectWithActiveSprint(String token, LocalDate today) throws Exception {
        long projectId = postJson(token, "/api/projects", """
                {"name":"Summary Flow","description":"Test","startDate":"%s","endDate":"%s","status":"IN_PROGRESS"}
                """.formatted(today.minusDays(30), today.plusDays(60))).get("id").asLong();
        long requirementId = postJson(token, "/api/projects/" + projectId + "/requirements", """
                {"title":"Login","description":"","color":"#e2560e"}
                """).get("id").asLong();
        postJson(token, "/api/requirements/" + requirementId + "/subtasks", """
                {"title":"Build form","description":"","priority":"MEDIUM","status":"TODO","effortPoints":3,"estimatedHours":4}
                """);
        postJson(token, "/api/projects/" + projectId + "/sprints", """
                {"sprintObjective":"Sprint one","startDate":"%s","endDate":"%s","plannedStoryPoints":3,"requirementIds":[%d],"sprintStatus":"ACTIVE"}
                """.formatted(today.minusDays(1), today.plusDays(5), requirementId));
        return projectId;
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
