package com.boostup.service;

import com.boostup.dto.DigestResponseDTO;
import com.boostup.dto.MemberDTO;
import com.boostup.dto.ProjectDetailDTO;
import com.boostup.dto.ProjectRequestDTO;
import com.boostup.model.Notification;
import com.boostup.model.ProjectRole;
import com.boostup.model.Projet;
import com.boostup.model.Sprint;
import com.boostup.model.Task;
import com.boostup.model.User;
import com.boostup.repository.ProjetRepository;
import com.boostup.repository.SprintRepository;
import com.boostup.repository.TaskRepository;
import com.boostup.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class ProjetService {

    private final ProjetRepository projetRepository;
    private final SprintRepository sprintRepository;
    private final TaskRepository taskRepository;
    private final UserRepository userRepository;
    private final AuthorizationService authorizationService;
    private final NotificationService notificationService;

    public ProjetService(
            ProjetRepository projetRepository,
            SprintRepository sprintRepository,
            TaskRepository taskRepository,
            UserRepository userRepository,
            AuthorizationService authorizationService,
            NotificationService notificationService
    ) {
        this.projetRepository = projetRepository;
        this.sprintRepository = sprintRepository;
        this.taskRepository = taskRepository;
        this.userRepository = userRepository;
        this.authorizationService = authorizationService;
        this.notificationService = notificationService;
    }

    public Projet createProjet(ProjectRequestDTO dto) {
        User creator = authorizationService.currentUser();
        Projet projet = new Projet();
        projet.setOwner(creator);
        if (projet.getMembers() == null) {
            projet.setMembers(new ArrayList<>());
        }
        projet.getMembers().add(creator);
        applyProjectFields(projet, dto);
        return projetRepository.save(projet);
    }

    public List<Projet> getAllProjets() {
        User user = authorizationService.currentUser();
        return projetRepository.findDistinctByOwnerIdOrMembersId(user.getId(), user.getId());
    }

    public Projet getProjetById(Long id) {
        return projetRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Projet not found"));
    }

    public Projet updateProjet(Long id, ProjectRequestDTO updatedProjet) {
        Projet projet = getProjetById(id);
        authorizationService.requireProjectEditor(id);

        applyProjectFields(projet, updatedProjet);

        return projetRepository.save(projet);
    }

    public void deleteProjet(Long id) {
        Projet projet = getProjetById(id);
        authorizationService.requireProjectOwner(id);
        projetRepository.delete(projet);
    }

    public ProjectDetailDTO getProjectDetail(Long id) {
        Projet project = getProjetById(id);
        Sprint activeSprint = sprintRepository.findByProjectIdAndIsActive(id, true)
                .orElse(null);
        List<Task> tasks = activeSprint == null ? List.of() : taskRepository.findBySprintSprintId(activeSprint.getSprintId());
        Long ownerId = project.getOwner() == null ? null : project.getOwner().getId();
        List<MemberDTO> memberDTOs = project.getMembers().stream()
                .map(member -> MemberDTO.from(
                        member,
                        ownerId != null && ownerId == member.getId() ? ProjectRole.OWNER : ProjectRole.MEMBER))
                .toList();
        return new ProjectDetailDTO(project, activeSprint, tasks, memberDTOs);
    }

    public Projet inviteMember(Long projectId, String email) {
        Projet project = getProjetById(projectId);
        User actor = authorizationService.requireProjectOwner(projectId);

        User invitee = userRepository.findByEmail(email.trim().toLowerCase())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User with email " + email + " not found"));

        boolean isOwner = project.getOwner() != null && project.getOwner().getId() == invitee.getId();
        boolean alreadyMember = isOwner || project.getMembers().stream().anyMatch(member -> member.getId() == invitee.getId());
        if (!alreadyMember) {
            project.getMembers().add(invitee);
        }

        Projet saved = projetRepository.save(project);
        if (!alreadyMember) {
            notificationService.send(
                    invitee.getId(),
                    actor,
                    Notification.NotificationType.PROJECT_INVITED,
                    project.getId(),
                    null,
                    "Added to a project",
                    actor.getFullName() + " added you to \"" + project.getName() + "\"."
            );
        }
        return saved;
    }

    public DigestResponseDTO getDigest(Long projectId, int hours) {
        getProjetById(projectId);
        int safeHours = hours <= 0 ? 24 : hours;
        LocalDateTime since = LocalDateTime.now().minusHours(safeHours);
        List<Task> changedTasks = taskRepository.findBySprintProjectIdAndUpdatedAtAfter(projectId, since);
        List<String> highlights = new ArrayList<>();

        for (Task task : changedTasks) {
            String assignee = task.getAssignee() == null ? "unassigned" : task.getAssignee().getFullName();
            highlights.add("Task '" + task.getTitle() + "' is " + task.getStatus() + " and assigned to " + assignee + ".");
        }

        String summary = changedTasks.isEmpty()
                ? "No task changes were detected in the last " + safeHours + " hours."
                : changedTasks.size() + " task change(s) were detected in the last " + safeHours + " hours.";

        return new DigestResponseDTO(projectId, since, changedTasks.size(), summary, highlights);
    }

    private void applyProjectFields(Projet projet, ProjectRequestDTO dto) {
        validateProjectRequest(dto);
        projet.setName(dto.getName().trim());
        projet.setDescription(dto.getDescription() == null ? "" : dto.getDescription().trim());
        projet.setStartDate(dto.getStartDate());
        projet.setEndDate(dto.getEndDate());
        projet.setStatus(dto.getStatus() == null ? Projet.ProjectStatus.PLANNED : dto.getStatus());
    }

    private void validateProjectRequest(ProjectRequestDTO dto) {
        if (dto.getName() == null || dto.getName().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "name is required");
        }
        if (dto.getStartDate() == null || dto.getEndDate() == null || !dto.getStartDate().isBefore(dto.getEndDate())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "startDate must be before endDate");
        }
    }
}
