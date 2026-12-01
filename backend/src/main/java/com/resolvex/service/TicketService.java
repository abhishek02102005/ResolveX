package com.resolvex.service;

import com.resolvex.dto.PagedResponse;
import com.resolvex.dto.TicketDtos;
import com.resolvex.entity.*;
import com.resolvex.enums.AssignmentType;
import com.resolvex.enums.NotificationType;
import com.resolvex.enums.RoleName;
import com.resolvex.enums.TicketPriority;
import com.resolvex.enums.TicketStatus;
import com.resolvex.exception.BadRequestException;
import com.resolvex.exception.ResourceNotFoundException;
import com.resolvex.repository.*;
import com.resolvex.security.UserPrincipal;
import com.resolvex.specification.TicketSpecification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

@Service
public class TicketService {

    private static final Logger logger = LoggerFactory.getLogger(TicketService.class);
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "id", "ticketCode", "title", "priority", "status", "createdAt", "updatedAt", "dueDate"
    );
    private static final Set<String> SAFE_EXTENSIONS = Set.of(
            ".png", ".jpg", ".jpeg", ".pdf", ".txt", ".csv", ".doc", ".docx", ".zip", ".log"
    );

    private final TicketRepository ticketRepository;
    private final UserRepository userRepository;
    private final CategoryRepository categoryRepository;
    private final TeamRepository teamRepository;
    private final TicketCommentRepository commentRepository;
    private final TicketHistoryRepository historyRepository;
    private final TicketAttachmentRepository attachmentRepository;
    private final AssignmentRepository assignmentRepository;
    private final SlaEscalationRepository slaEscalationRepository;
    private final AssignmentEngine assignmentEngine;
    private final SlaService slaService;
    private final NotificationService notificationService;
    private final AuditService auditService;

    @Value("${app.upload.dir:./uploads}")
    private String uploadDir;

    public TicketService(TicketRepository ticketRepository,
                         UserRepository userRepository,
                         CategoryRepository categoryRepository,
                         TeamRepository teamRepository,
                         TicketCommentRepository commentRepository,
                         TicketHistoryRepository historyRepository,
                         TicketAttachmentRepository attachmentRepository,
                         AssignmentRepository assignmentRepository,
                         SlaEscalationRepository slaEscalationRepository,
                         AssignmentEngine assignmentEngine,
                         SlaService slaService,
                         NotificationService notificationService,
                         AuditService auditService) {
        this.ticketRepository = ticketRepository;
        this.userRepository = userRepository;
        this.categoryRepository = categoryRepository;
        this.teamRepository = teamRepository;
        this.commentRepository = commentRepository;
        this.historyRepository = historyRepository;
        this.attachmentRepository = attachmentRepository;
        this.assignmentRepository = assignmentRepository;
        this.slaEscalationRepository = slaEscalationRepository;
        this.assignmentEngine = assignmentEngine;
        this.slaService = slaService;
        this.notificationService = notificationService;
        this.auditService = auditService;
    }

    @Transactional
    public TicketDtos.TicketDto createTicket(TicketDtos.CreateTicketRequest request, UserPrincipal currentUser) {
        User creator = userRepository.findById(currentUser.getId())
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", currentUser.getId()));

        Category category = categoryRepository.findById(request.getCategoryId())
                .orElseThrow(() -> new ResourceNotFoundException("Category", "id", request.getCategoryId()));

        TicketPriority priority = request.getPriority() != null ? request.getPriority() : category.getDefaultPriority();

        Team team = null;
        if (request.getTeamId() != null) {
            team = teamRepository.findById(request.getTeamId())
                    .orElseThrow(() -> new ResourceNotFoundException("Team", "id", request.getTeamId()));
        }

        Ticket ticket = new Ticket();
        ticket.setTitle(request.getTitle().trim());
        ticket.setDescription(request.getDescription().trim());
        ticket.setCategory(category);
        ticket.setPriority(priority);
        ticket.setCreatedBy(creator);
        ticket.setTeam(team);
        ticket.setStatus(TicketStatus.OPEN);

        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime dueDate = slaService.calculateDueDate(priority, now);
        ticket.setDueDate(dueDate);

        String ticketCode = generateUniqueTicketCode();
        ticket.setTicketCode(ticketCode);

        User assignee = null;
        AssignmentType assignType = AssignmentType.AUTOMATIC;
        String assignReason = "Automated Workload-Based Assignment";

        if (request.getAssignedToId() != null && isManagerOrAdmin(currentUser)) {
            assignee = validateAssignableStaff(request.getAssignedToId());
            assignType = AssignmentType.MANUAL;
            assignReason = "Manual pre-assignment on ticket creation";
        } else {
            Optional<User> bestAssignee = assignmentEngine.findBestAssignee(category, team);
            if (bestAssignee.isPresent()) {
                assignee = bestAssignee.get();
            }
        }

        if (assignee != null) {
            ticket.setAssignedTo(assignee);
            ticket.setStatus(TicketStatus.ASSIGNED);
        }

        Ticket savedTicket = ticketRepository.save(ticket);

        TicketHistory history = new TicketHistory(savedTicket, creator, "CREATE", null, null, "Ticket created with status " + savedTicket.getStatus());
        historyRepository.save(history);

        if (assignee != null) {
            Assignment assignment = new Assignment(savedTicket, creator, assignee, assignReason, assignType);
            assignmentRepository.save(assignment);

            notificationService.createAndSendNotification(
                    assignee,
                    "New Ticket Assigned: " + ticketCode,
                    "You have been assigned to ticket " + ticketCode + " (" + priority + "): " + ticket.getTitle(),
                    NotificationType.TICKET_ASSIGNED,
                    savedTicket.getId(),
                    "TICKET"
            );
        }

        notificationService.createAndSendNotification(
                creator,
                "Ticket Submitted: " + ticketCode,
                "Your ticket " + ticketCode + " has been received and is currently " + savedTicket.getStatus(),
                NotificationType.TICKET_CREATED,
                savedTicket.getId(),
                "TICKET"
        );

        auditService.logAction(creator, creator.getUsername(), "CREATE_TICKET", "TICKET", savedTicket.getId(),
                "Created ticket " + ticketCode + " with priority " + priority, "API");

        return toDto(savedTicket);
    }

    @Transactional(readOnly = true)
    public TicketDtos.TicketDetailDto getTicketById(Long id, UserPrincipal currentUser) {
        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", "id", id));

        verifyTicketAccess(ticket, currentUser);

        TicketDtos.TicketDetailDto detailDto = toDetailDto(ticket);

        List<TicketComment> comments;
        if (isCustomer(currentUser)) {
            comments = commentRepository.findByTicketIdAndIsInternalFalseOrderByCreatedAtAsc(id);
        } else {
            comments = commentRepository.findByTicketIdOrderByCreatedAtAsc(id);
        }
        detailDto.setComments(comments.stream().map(this::toCommentDto).collect(Collectors.toList()));

        List<TicketHistory> histories = historyRepository.findByTicketIdOrderByCreatedAtDesc(id);
        detailDto.setHistory(histories.stream().map(this::toHistoryDto).collect(Collectors.toList()));

        List<TicketAttachment> attachments = attachmentRepository.findByTicketIdOrderByCreatedAtDesc(id);
        detailDto.setAttachments(attachments.stream().map(this::toAttachmentDto).collect(Collectors.toList()));

        return detailDto;
    }

    @Transactional(readOnly = true)
    public PagedResponse<TicketDtos.TicketDto> searchTickets(
            String search,
            TicketStatus status,
            TicketPriority priority,
            Long categoryId,
            Long teamId,
            Long assignedToId,
            Boolean isOverdue,
            OffsetDateTime startDate,
            OffsetDateTime endDate,
            int page,
            int size,
            String sortBy,
            String sortDir,
            UserPrincipal currentUser
    ) {
        Long enforceCreatedBy = null;
        Long employeeScopeUserId = null;
        Long managerScopeDeptId = null;

        if (isCustomer(currentUser)) {
            enforceCreatedBy = currentUser.getId();
        } else if (isEmployee(currentUser)) {
            employeeScopeUserId = currentUser.getId();
        } else if (isManager(currentUser)) {
            User manager = userRepository.findById(currentUser.getId()).orElse(null);
            if (manager != null && manager.getDepartment() != null) {
                managerScopeDeptId = manager.getDepartment().getId();
            }
        }

        String safeSortField = StringUtils.hasText(sortBy) && ALLOWED_SORT_FIELDS.contains(sortBy.trim())
                ? sortBy.trim()
                : "createdAt";
        Sort sort = Sort.by("asc".equalsIgnoreCase(sortDir) ? Sort.Direction.ASC : Sort.Direction.DESC, safeSortField);
        int boundedSize = Math.min(Math.max(size, 1), 100);
        Pageable pageable = PageRequest.of(Math.max(page, 0), boundedSize, sort);

        Specification<Ticket> spec = TicketSpecification.withFilters(
                search, status, priority, categoryId, teamId, assignedToId,
                enforceCreatedBy, employeeScopeUserId, managerScopeDeptId, currentUser.getId(),
                isOverdue, startDate, endDate
        );

        Page<Ticket> ticketPage = ticketRepository.findAll(spec, pageable);
        List<TicketDtos.TicketDto> dtos = ticketPage.getContent().stream().map(this::toDto).collect(Collectors.toList());

        return new PagedResponse<>(dtos, ticketPage.getNumber(), ticketPage.getSize(),
                ticketPage.getTotalElements(), ticketPage.getTotalPages(), ticketPage.isLast());
    }

    @Transactional
    public TicketDtos.TicketDto updateTicket(Long id, TicketDtos.UpdateTicketRequest request, UserPrincipal currentUser) {
        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", "id", id));

        verifyTicketAccess(ticket, currentUser);
        User user = userRepository.findById(currentUser.getId()).orElse(null);

        if (isCustomer(currentUser)) {
            if (ticket.getStatus() != TicketStatus.OPEN && ticket.getStatus() != TicketStatus.REOPENED) {
                throw new AccessDeniedException("Customers can only edit ticket details while status is OPEN or REOPENED");
            }
            if (request.getPriority() != null || request.getTeamId() != null || request.getCategoryId() != null) {
                throw new AccessDeniedException("Customers cannot modify ticket priority, category, or team after submission");
            }
        } else if (isEmployee(currentUser)) {
            if (request.getPriority() != null || request.getTeamId() != null) {
                throw new AccessDeniedException("Only Managers or Administrators can alter ticket priority or team routing");
            }
        }

        if (StringUtils.hasText(request.getTitle()) && !request.getTitle().trim().equals(ticket.getTitle())) {
            historyRepository.save(new TicketHistory(ticket, user, "UPDATE_TITLE", "title", ticket.getTitle(), request.getTitle().trim()));
            ticket.setTitle(request.getTitle().trim());
        }

        if (StringUtils.hasText(request.getDescription()) && !request.getDescription().trim().equals(ticket.getDescription())) {
            historyRepository.save(new TicketHistory(ticket, user, "UPDATE_DESCRIPTION", "description", ticket.getDescription(), request.getDescription().trim()));
            ticket.setDescription(request.getDescription().trim());
        }

        if (request.getCategoryId() != null && (ticket.getCategory() == null || !request.getCategoryId().equals(ticket.getCategory().getId()))) {
            Category newCategory = categoryRepository.findById(request.getCategoryId())
                    .orElseThrow(() -> new ResourceNotFoundException("Category", "id", request.getCategoryId()));
            String oldCatName = ticket.getCategory() != null ? ticket.getCategory().getName() : "None";
            historyRepository.save(new TicketHistory(ticket, user, "UPDATE_CATEGORY", "category", oldCatName, newCategory.getName()));
            ticket.setCategory(newCategory);
        }

        if (request.getPriority() != null && !request.getPriority().equals(ticket.getPriority())) {
            historyRepository.save(new TicketHistory(ticket, user, "UPDATE_PRIORITY", "priority", ticket.getPriority().name(), request.getPriority().name()));
            ticket.setPriority(request.getPriority());
            ticket.setDueDate(slaService.calculateDueDate(ticket.getPriority(), ticket.getCreatedAt()));
        }

        if (request.getTeamId() != null) {
            Team newTeam = teamRepository.findById(request.getTeamId())
                    .orElseThrow(() -> new ResourceNotFoundException("Team", "id", request.getTeamId()));
            String oldTeamName = ticket.getTeam() != null ? ticket.getTeam().getName() : "None";
            historyRepository.save(new TicketHistory(ticket, user, "UPDATE_TEAM", "team", oldTeamName, newTeam.getName()));
            ticket.setTeam(newTeam);
        }

        Ticket saved = ticketRepository.save(ticket);
        return toDto(saved);
    }

    @Transactional
    public TicketDtos.TicketDto updateStatus(Long id, TicketDtos.TicketStatusUpdateRequest request, UserPrincipal currentUser) {
        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", "id", id));

        verifyTicketAccess(ticket, currentUser);

        User user = userRepository.findById(currentUser.getId()).orElse(null);
        TicketStatus currentStatus = ticket.getStatus();
        TicketStatus targetStatus = request.getStatus();

        if (currentStatus == targetStatus) {
            return toDto(ticket);
        }

        validateStatusTransition(ticket, currentStatus, targetStatus, currentUser);

        ticket.setStatus(targetStatus);
        OffsetDateTime now = OffsetDateTime.now();

        if (targetStatus == TicketStatus.RESOLVED) {
            ticket.setResolvedAt(now);
            if (StringUtils.hasText(request.getNotes())) {
                ticket.setResolutionNotes(request.getNotes().trim());
            }
            resolveOpenEscalations(ticket.getId());
        } else if (targetStatus == TicketStatus.CLOSED) {
            if (ticket.getResolvedAt() == null) {
                ticket.setResolvedAt(now);
            }
            ticket.setClosedAt(now);
            resolveOpenEscalations(ticket.getId());
        } else if (targetStatus == TicketStatus.REOPENED) {
            ticket.setResolvedAt(null);
            ticket.setClosedAt(null);
        }

        Ticket saved = ticketRepository.save(ticket);

        String noteMsg = StringUtils.hasText(request.getNotes()) ? " - Notes: " + request.getNotes().trim() : "";
        TicketHistory history = new TicketHistory(saved, user, "STATUS_CHANGE", "status", currentStatus.name(), targetStatus.name() + noteMsg);
        historyRepository.save(history);

        if (ticket.getCreatedBy() != null && !ticket.getCreatedBy().getId().equals(currentUser.getId())) {
            notificationService.createAndSendNotification(
                    ticket.getCreatedBy(),
                    "Ticket Status Changed: " + ticket.getTicketCode(),
                    "Your ticket status changed from " + currentStatus + " to " + targetStatus,
                    NotificationType.STATUS_CHANGED,
                    ticket.getId(),
                    "TICKET"
            );
        }

        if (ticket.getAssignedTo() != null && !ticket.getAssignedTo().getId().equals(currentUser.getId())) {
            notificationService.createAndSendNotification(
                    ticket.getAssignedTo(),
                    "Ticket Status Updated: " + ticket.getTicketCode(),
                    "Ticket status updated to " + targetStatus + " by " + currentUser.getFullName(),
                    NotificationType.STATUS_CHANGED,
                    ticket.getId(),
                    "TICKET"
            );
        }

        auditService.logAction(user, currentUser.getUsername(), "STATUS_CHANGE", "TICKET", ticket.getId(),
                "Changed status from " + currentStatus + " to " + targetStatus, "API");

        return toDto(saved);
    }

    @Transactional
    public TicketDtos.TicketDto assignTicket(Long id, TicketDtos.AssignTicketRequest request, UserPrincipal currentUser) {
        if (!isManagerOrAdmin(currentUser)) {
            throw new AccessDeniedException("Only Managers or Administrators can assign tickets");
        }

        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", "id", id));

        verifyTicketAccess(ticket, currentUser);

        if (request.getTeamId() != null) {
            Team team = teamRepository.findById(request.getTeamId())
                    .orElseThrow(() -> new ResourceNotFoundException("Team", "id", request.getTeamId()));
            ticket.setTeam(team);
        }

        User assigner = userRepository.findById(currentUser.getId()).orElse(null);

        User assignee;
        AssignmentType type = AssignmentType.MANUAL;
        String reason = request.getReason();

        if (request.getAssignedToId() != null) {
            assignee = validateAssignableStaff(request.getAssignedToId());
        } else {
            type = AssignmentType.AUTOMATIC;
            reason = StringUtils.hasText(request.getReason()) ? request.getReason() : "Auto-assignment requested by manager";
            Optional<User> best = assignmentEngine.findBestAssignee(ticket.getCategory(), ticket.getTeam());
            if (best.isPresent()) {
                assignee = best.get();
            } else {
                throw new BadRequestException("No eligible support employees found for auto-assignment.");
            }
        }

        String oldAssigneeName = ticket.getAssignedTo() != null ? ticket.getAssignedTo().getFullName() : "Unassigned";
        ticket.setAssignedTo(assignee);
        if (ticket.getStatus() == TicketStatus.OPEN || ticket.getStatus() == TicketStatus.REOPENED) {
            ticket.setStatus(TicketStatus.ASSIGNED);
        }

        Ticket saved = ticketRepository.save(ticket);

        Assignment assignment = new Assignment(saved, assigner, assignee, reason, type);
        assignmentRepository.save(assignment);

        TicketHistory history = new TicketHistory(saved, assigner, "ASSIGNMENT", "assignedTo", oldAssigneeName, assignee.getFullName());
        historyRepository.save(history);

        notificationService.createAndSendNotification(
                assignee,
                "Ticket Assigned: " + ticket.getTicketCode(),
                "You have been assigned to ticket " + ticket.getTicketCode() + ": " + ticket.getTitle(),
                NotificationType.TICKET_ASSIGNED,
                ticket.getId(),
                "TICKET"
        );

        auditService.logAction(assigner, currentUser.getUsername(), "ASSIGN_TICKET", "TICKET", ticket.getId(),
                "Assigned to " + assignee.getFullName() + " (" + type + ")", "API");

        return toDto(saved);
    }

    @Transactional
    public TicketDtos.TicketCommentDto addComment(Long ticketId, TicketDtos.CreateCommentRequest request, UserPrincipal currentUser) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", "id", ticketId));

        verifyTicketAccess(ticket, currentUser);

        User author = userRepository.findById(currentUser.getId()).orElse(null);

        boolean isInternal = Boolean.TRUE.equals(request.getIsInternal());
        if (isCustomer(currentUser)) {
            isInternal = false;
        }

        TicketComment comment = new TicketComment(ticket, author, request.getCommentText().trim(), isInternal);
        TicketComment saved = commentRepository.save(comment);

        String commentNote = isInternal ? "Added internal note" : "Added public comment";
        historyRepository.save(new TicketHistory(ticket, author, "COMMENT", null, null, commentNote));

        if (!isInternal) {
            if (ticket.getCreatedBy() != null && !ticket.getCreatedBy().getId().equals(currentUser.getId())) {
                notificationService.createAndSendNotification(
                        ticket.getCreatedBy(),
                        "New Comment on " + ticket.getTicketCode(),
                        currentUser.getFullName() + " commented: " + truncate(request.getCommentText(), 80),
                        NotificationType.COMMENT_ADDED,
                        ticket.getId(),
                        "TICKET"
                );
            }
            if (ticket.getAssignedTo() != null && !ticket.getAssignedTo().getId().equals(currentUser.getId())) {
                notificationService.createAndSendNotification(
                        ticket.getAssignedTo(),
                        "New Comment on " + ticket.getTicketCode(),
                        currentUser.getFullName() + " commented: " + truncate(request.getCommentText(), 80),
                        NotificationType.COMMENT_ADDED,
                        ticket.getId(),
                        "TICKET"
                );
            }
        }

        return toCommentDto(saved);
    }

    @Transactional
    public TicketDtos.TicketAttachmentDto uploadAttachment(Long ticketId, MultipartFile file, UserPrincipal currentUser) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", "id", ticketId));

        verifyTicketAccess(ticket, currentUser);

        User uploader = userRepository.findById(currentUser.getId()).orElse(null);

        if (file == null || file.isEmpty()) {
            throw new BadRequestException("Uploaded file cannot be empty");
        }

        if (file.getSize() > 10 * 1024 * 1024) {
            throw new BadRequestException("File size exceeds 10MB maximum limit");
        }

        String rawName = file.getOriginalFilename();
        if (!StringUtils.hasText(rawName)) {
            throw new BadRequestException("File name cannot be empty");
        }

        // Strip any directory segments to prevent path traversal
        String originalFilename = Paths.get(StringUtils.cleanPath(rawName)).getFileName().toString();
        if (originalFilename.contains("..")) {
            throw new BadRequestException("Invalid filename sequence detected");
        }

        String ext = originalFilename.contains(".")
                ? originalFilename.substring(originalFilename.lastIndexOf(".")).toLowerCase()
                : "";
        if (!SAFE_EXTENSIONS.contains(ext)) {
            throw new BadRequestException("File type not allowed: " + ext);
        }

        String storedFileName = UUID.randomUUID() + "_" + originalFilename;
        Path uploadRoot = Paths.get(uploadDir).toAbsolutePath().normalize();

        try {
            Files.createDirectories(uploadRoot);
            Path targetLocation = uploadRoot.resolve(storedFileName).normalize();
            if (!targetLocation.startsWith(uploadRoot)) {
                throw new BadRequestException("Invalid upload storage path");
            }

            Files.copy(file.getInputStream(), targetLocation, StandardCopyOption.REPLACE_EXISTING);

            TicketAttachment attachment = new TicketAttachment();
            attachment.setTicket(ticket);
            attachment.setFileName(originalFilename);
            attachment.setFileType(file.getContentType());
            attachment.setFileSize(file.getSize());
            attachment.setStoragePath(storedFileName);
            attachment.setUploadedBy(uploader);

            TicketAttachment saved = attachmentRepository.save(attachment);

            historyRepository.save(new TicketHistory(ticket, uploader, "ATTACHMENT", "file", null, "Uploaded " + originalFilename));
            auditService.logAction(uploader, currentUser.getUsername(), "UPLOAD_ATTACHMENT", "TICKET", ticket.getId(),
                    "Uploaded attachment " + originalFilename, "API");

            return toAttachmentDto(saved);
        } catch (IOException e) {
            logger.error("Failed to store uploaded file for ticket {}", ticketId, e);
            throw new BadRequestException("Failed to store uploaded file");
        }
    }

    @Transactional(readOnly = true)
    public AttachmentDownload downloadAttachment(Long ticketId, Long attachmentId, UserPrincipal currentUser) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", "id", ticketId));

        verifyTicketAccess(ticket, currentUser);

        TicketAttachment attachment = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new ResourceNotFoundException("TicketAttachment", "id", attachmentId));

        if (!attachment.getTicket().getId().equals(ticketId)) {
            throw new ResourceNotFoundException("TicketAttachment", "id", attachmentId);
        }

        Path uploadRoot = Paths.get(uploadDir).toAbsolutePath().normalize();
        Path storedPath = Paths.get(attachment.getStoragePath());
        Path resolved = storedPath.isAbsolute()
                ? storedPath.normalize()
                : uploadRoot.resolve(storedPath).normalize();

        if (!resolved.startsWith(uploadRoot) || !Files.exists(resolved)) {
            throw new ResourceNotFoundException("Attachment file", "id", attachmentId);
        }

        try {
            Resource resource = new UrlResource(resolved.toUri());
            if (!resource.exists() || !resource.isReadable()) {
                throw new ResourceNotFoundException("Attachment file", "id", attachmentId);
            }
            return new AttachmentDownload(resource, attachment.getFileName(), attachment.getFileType());
        } catch (MalformedURLException e) {
            throw new ResourceNotFoundException("Attachment file", "id", attachmentId);
        }
    }

    public record AttachmentDownload(Resource resource, String fileName, String contentType) {}

    private void verifyTicketAccess(Ticket ticket, UserPrincipal currentUser) {
        if (isAdmin(currentUser)) {
            return;
        }
        if (isCustomer(currentUser)) {
            if (ticket.getCreatedBy() == null || !ticket.getCreatedBy().getId().equals(currentUser.getId())) {
                throw new AccessDeniedException("You are not authorized to access this ticket");
            }
            return;
        }
        if (isEmployee(currentUser)) {
            boolean isAssigned = ticket.getAssignedTo() != null && ticket.getAssignedTo().getId().equals(currentUser.getId());
            boolean isCreator = ticket.getCreatedBy() != null && ticket.getCreatedBy().getId().equals(currentUser.getId());
            if (!isAssigned && !isCreator) {
                throw new AccessDeniedException("Employees can only access tickets assigned to or created by them");
            }
            return;
        }
        if (isManager(currentUser)) {
            User manager = userRepository.findById(currentUser.getId()).orElse(null);
            if (manager == null || manager.getDepartment() == null) {
                return;
            }
            Long deptId = manager.getDepartment().getId();
            boolean inCategoryDept = ticket.getCategory() != null && ticket.getCategory().getDepartment() != null
                    && deptId.equals(ticket.getCategory().getDepartment().getId());
            boolean inTeamDept = ticket.getTeam() != null && ticket.getTeam().getDepartment() != null
                    && deptId.equals(ticket.getTeam().getDepartment().getId());
            boolean inAssigneeDept = ticket.getAssignedTo() != null && ticket.getAssignedTo().getDepartment() != null
                    && deptId.equals(ticket.getAssignedTo().getDepartment().getId());
            boolean isCreator = ticket.getCreatedBy() != null && currentUser.getId().equals(ticket.getCreatedBy().getId());

            if (!inCategoryDept && !inTeamDept && !inAssigneeDept && !isCreator) {
                throw new AccessDeniedException("Managers can only access tickets within their authorized department");
            }
        }
    }

    private User validateAssignableStaff(Long userId) {
        User assignee = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));
        if (!Boolean.TRUE.equals(assignee.getActive())) {
            throw new BadRequestException("Cannot assign ticket to an inactive user");
        }
        if (assignee.getRole().getName() == RoleName.CUSTOMER) {
            throw new BadRequestException("Cannot assign a support ticket to a CUSTOMER account");
        }
        return assignee;
    }

    private void validateStatusTransition(Ticket ticket, TicketStatus current, TicketStatus target, UserPrincipal user) {
        if (isCustomer(user)) {
            boolean customerAllowed = current == TicketStatus.RESOLVED
                    && (target == TicketStatus.REOPENED || target == TicketStatus.CLOSED);
            if (!customerAllowed) {
                throw new AccessDeniedException("Customers can only REOPEN or CLOSE their own RESOLVED tickets");
            }
            return;
        }

        if (isEmployee(user)) {
            boolean isAssigned = ticket.getAssignedTo() != null && ticket.getAssignedTo().getId().equals(user.getId());
            if (!isAssigned) {
                throw new AccessDeniedException("Only the assigned employee can update work status on this ticket");
            }
            if (target == TicketStatus.CLOSED || target == TicketStatus.OPEN || target == TicketStatus.ASSIGNED) {
                throw new AccessDeniedException("Employees can transition assigned tickets to IN_PROGRESS, ON_HOLD, or RESOLVED");
            }
        }

        boolean valid = switch (current) {
            case OPEN -> (target == TicketStatus.ASSIGNED || target == TicketStatus.IN_PROGRESS || target == TicketStatus.ON_HOLD || target == TicketStatus.RESOLVED);
            case ASSIGNED -> (target == TicketStatus.IN_PROGRESS || target == TicketStatus.ON_HOLD || target == TicketStatus.RESOLVED);
            case IN_PROGRESS -> (target == TicketStatus.ON_HOLD || target == TicketStatus.RESOLVED);
            case ON_HOLD -> (target == TicketStatus.IN_PROGRESS || target == TicketStatus.RESOLVED);
            case RESOLVED -> (target == TicketStatus.CLOSED || target == TicketStatus.REOPENED);
            case CLOSED -> (target == TicketStatus.REOPENED);
            case REOPENED -> (target == TicketStatus.ASSIGNED || target == TicketStatus.IN_PROGRESS || target == TicketStatus.ON_HOLD || target == TicketStatus.RESOLVED);
        };

        if (!valid) {
            throw new BadRequestException("Invalid ticket status transition from " + current + " to " + target);
        }
    }

    private void resolveOpenEscalations(Long ticketId) {
        List<SlaEscalation> escalations = slaEscalationRepository.findByTicketIdOrderByCreatedAtDesc(ticketId);
        for (SlaEscalation esc : escalations) {
            if (!Boolean.TRUE.equals(esc.getResolved())) {
                esc.setResolved(true);
                slaEscalationRepository.save(esc);
            }
        }
    }

    private String generateUniqueTicketCode() {
        long base = 1001 + ticketRepository.count();
        String candidate = "TICK-" + base;
        int attempts = 0;
        while (ticketRepository.existsByTicketCode(candidate)) {
            attempts++;
            int suffix = ThreadLocalRandom.current().nextInt(100, 999);
            candidate = "TICK-" + base + "-" + suffix;
            if (attempts > 10) {
                candidate = "TICK-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                break;
            }
        }
        return candidate;
    }

    private boolean isAdmin(UserPrincipal user) {
        return "ADMIN".equalsIgnoreCase(user.getRole());
    }

    private boolean isManager(UserPrincipal user) {
        return "MANAGER".equalsIgnoreCase(user.getRole());
    }

    private boolean isManagerOrAdmin(UserPrincipal user) {
        return isAdmin(user) || isManager(user);
    }

    private boolean isEmployee(UserPrincipal user) {
        return "EMPLOYEE".equalsIgnoreCase(user.getRole());
    }

    private boolean isCustomer(UserPrincipal user) {
        return "CUSTOMER".equalsIgnoreCase(user.getRole());
    }

    private String truncate(String text, int maxLength) {
        if (text == null) return "";
        return text.length() <= maxLength ? text : text.substring(0, maxLength) + "...";
    }

    public TicketDtos.TicketDto toDto(Ticket t) {
        TicketDtos.TicketDto dto = new TicketDtos.TicketDto();
        populateBaseTicketFields(t, dto);
        return dto;
    }

    private TicketDtos.TicketDetailDto toDetailDto(Ticket t) {
        TicketDtos.TicketDetailDto dto = new TicketDtos.TicketDetailDto();
        populateBaseTicketFields(t, dto);
        return dto;
    }

    private void populateBaseTicketFields(Ticket t, TicketDtos.TicketDto dto) {
        dto.setId(t.getId());
        dto.setTicketCode(t.getTicketCode());
        dto.setTitle(t.getTitle());
        dto.setDescription(t.getDescription());
        if (t.getCategory() != null) {
            dto.setCategoryId(t.getCategory().getId());
            dto.setCategoryName(t.getCategory().getName());
        }
        dto.setPriority(t.getPriority());
        dto.setStatus(t.getStatus());
        if (t.getCreatedBy() != null) {
            dto.setCreatedById(t.getCreatedBy().getId());
            dto.setCreatedByName(t.getCreatedBy().getFullName());
            dto.setCreatedByEmail(t.getCreatedBy().getEmail());
        }
        if (t.getAssignedTo() != null) {
            dto.setAssignedToId(t.getAssignedTo().getId());
            dto.setAssignedToName(t.getAssignedTo().getFullName());
        }
        if (t.getTeam() != null) {
            dto.setTeamId(t.getTeam().getId());
            dto.setTeamName(t.getTeam().getName());
        }
        dto.setDueDate(t.getDueDate());
        dto.setResolvedAt(t.getResolvedAt());
        dto.setClosedAt(t.getClosedAt());
        dto.setResolutionNotes(t.getResolutionNotes());
        dto.setIsOverdue(t.getIsOverdue());
        dto.setCreatedAt(t.getCreatedAt());
        dto.setUpdatedAt(t.getUpdatedAt());
    }

    private TicketDtos.TicketCommentDto toCommentDto(TicketComment c) {
        TicketDtos.TicketCommentDto dto = new TicketDtos.TicketCommentDto();
        dto.setId(c.getId());
        dto.setTicketId(c.getTicket().getId());
        if (c.getUser() != null) {
            dto.setUserId(c.getUser().getId());
            dto.setUsername(c.getUser().getUsername());
            dto.setUserFullName(c.getUser().getFullName());
            dto.setUserRole(c.getUser().getRole().getName().name());
        }
        dto.setCommentText(c.getCommentText());
        dto.setIsInternal(c.getIsInternal());
        dto.setCreatedAt(c.getCreatedAt());
        return dto;
    }

    private TicketDtos.TicketHistoryDto toHistoryDto(TicketHistory h) {
        TicketDtos.TicketHistoryDto dto = new TicketDtos.TicketHistoryDto();
        dto.setId(h.getId());
        dto.setTicketId(h.getTicket().getId());
        if (h.getChangedBy() != null) {
            dto.setChangedById(h.getChangedBy().getId());
            dto.setChangedByName(h.getChangedBy().getFullName());
        }
        dto.setAction(h.getAction());
        dto.setFieldName(h.getFieldName());
        dto.setOldValue(h.getOldValue());
        dto.setNewValue(h.getNewValue());
        dto.setCreatedAt(h.getCreatedAt());
        return dto;
    }

    private TicketDtos.TicketAttachmentDto toAttachmentDto(TicketAttachment a) {
        TicketDtos.TicketAttachmentDto dto = new TicketDtos.TicketAttachmentDto();
        dto.setId(a.getId());
        dto.setTicketId(a.getTicket().getId());
        dto.setFileName(a.getFileName());
        dto.setFileType(a.getFileType());
        dto.setFileSize(a.getFileSize());
        dto.setUploadedByName(a.getUploadedBy() != null ? a.getUploadedBy().getFullName() : "Unknown");
        dto.setCreatedAt(a.getCreatedAt());
        return dto;
    }
}
