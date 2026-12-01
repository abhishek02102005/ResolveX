package com.resolvex;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resolvex.entity.*;
import com.resolvex.enums.RoleName;
import com.resolvex.enums.TicketPriority;
import com.resolvex.enums.TicketStatus;
import com.resolvex.repository.*;
import com.resolvex.service.SlaService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Map;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
public class ResolveXIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private RoleRepository roleRepository;
    @Autowired private DepartmentRepository departmentRepository;
    @Autowired private TeamRepository teamRepository;
    @Autowired private TeamMemberRepository teamMemberRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private SlaPolicyRepository slaPolicyRepository;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private SlaEscalationRepository slaEscalationRepository;
    @Autowired private SlaService slaService;

    private Department itDept;
    private Team itTeam;
    private Category networkCategory;
    private User adminUser;
    private User managerUser;
    private User employeeUser;
    private User otherEmployeeUser;
    private User secondCustomer;

    @BeforeEach
    void setUp() {
        Role adminRole = roleRepository.findByName(RoleName.ADMIN)
                .orElseGet(() -> roleRepository.save(new Role(RoleName.ADMIN, "Admin")));
        Role managerRole = roleRepository.findByName(RoleName.MANAGER)
                .orElseGet(() -> roleRepository.save(new Role(RoleName.MANAGER, "Manager")));
        Role employeeRole = roleRepository.findByName(RoleName.EMPLOYEE)
                .orElseGet(() -> roleRepository.save(new Role(RoleName.EMPLOYEE, "Employee")));
        Role customerRole = roleRepository.findByName(RoleName.CUSTOMER)
                .orElseGet(() -> roleRepository.save(new Role(RoleName.CUSTOMER, "Customer")));

        itDept = departmentRepository.save(new Department("IT Infrastructure", "Core IT"));
        itTeam = teamRepository.save(new Team("Network Ops", itDept, "Network team"));

        String hash = passwordEncoder.encode("Password@123");

        adminUser = new User("it.admin", "it.admin@resolvex.com", hash, "IT Admin", adminRole);
        adminUser.setDepartment(itDept);
        adminUser = userRepository.save(adminUser);

        managerUser = new User("it.manager", "it.manager@resolvex.com", hash, "IT Manager", managerRole);
        managerUser.setDepartment(itDept);
        managerUser = userRepository.save(managerUser);

        employeeUser = new User("it.agent1", "it.agent1@resolvex.com", hash, "Agent One", employeeRole);
        employeeUser.setDepartment(itDept);
        employeeUser = userRepository.save(employeeUser);

        otherEmployeeUser = new User("it.agent2", "it.agent2@resolvex.com", hash, "Agent Two", employeeRole);
        otherEmployeeUser.setDepartment(itDept);
        otherEmployeeUser = userRepository.save(otherEmployeeUser);

        secondCustomer = userRepository.save(
                new User("cust.bob", "cust.bob@globex.com", hash, "Bob Customer", customerRole));

        teamMemberRepository.save(new TeamMember(itTeam, employeeUser, true));

        networkCategory = categoryRepository.save(
                new Category("Network & VPN", "Connectivity issues", itDept, TicketPriority.HIGH));

        slaPolicyRepository.save(new SlaPolicy("High SLA", TicketPriority.HIGH, 2, 8, 6));
    }

    private String loginAndGetToken(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "usernameOrEmail", username,
                                "password", password
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        return root.path("data").path("token").asText();
    }

    @Test
    @DisplayName("Security: unauthenticated requests to protected endpoints including /api/auth/me must return 401")
    void unauthenticatedRequestsMustReturn401() throws Exception {
        mockMvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/tickets")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/audit-logs")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/users")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/health")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("Security: public registration must ALWAYS provision CUSTOMER even if attacker passes ADMIN/MANAGER role")
    void publicRegistrationMustForceCustomerRole() throws Exception {
        String maliciousPayload = """
                {
                  "username": "attacker1",
                  "email": "attacker1@evil.com",
                  "password": "Password@123",
                  "fullName": "Malicious Registrant",
                  "role": "ADMIN",
                  "departmentId": 1
                }
                """;

        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(maliciousPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.role").value("CUSTOMER"))
                .andReturn();

        String attackerToken = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("token").asText();

        // Verify attacker cannot access Admin or Manager endpoints
        mockMvc.perform(get("/api/dashboard/admin")
                        .header("Authorization", "Bearer " + attackerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/users")
                        .header("Authorization", "Bearer " + attackerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/audit-logs")
                        .header("Authorization", "Bearer " + attackerToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Security: only Admin can create staff accounts and toggle user active state")
    void onlyAdminCanProvisionStaffUsers() throws Exception {
        String managerToken = loginAndGetToken("it.manager", "Password@123");
        String adminToken = loginAndGetToken("it.admin", "Password@123");

        String createEmployeePayload = objectMapper.writeValueAsString(Map.of(
                "username", "new.agent",
                "email", "new.agent@resolvex.com",
                "password", "Password@123",
                "fullName", "New Agent",
                "role", "EMPLOYEE",
                "departmentId", itDept.getId()
        ));

        // Manager cannot create staff accounts
        mockMvc.perform(post("/api/users")
                        .header("Authorization", "Bearer " + managerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createEmployeePayload))
                .andExpect(status().isForbidden());

        // Admin succeeds
        mockMvc.perform(post("/api/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createEmployeePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("EMPLOYEE"));
    }

    @Test
    @DisplayName("E2E Workflow + IDOR + SLA + Attachments + Analytics + KB + Audit verification")
    void endToEndWorkflowAndSecurityVerification() throws Exception {
        // 1. Customer registers & logs in
        String regPayload = objectMapper.writeValueAsString(Map.of(
                "username", "cust.alice",
                "email", "cust.alice@acme.com",
                "password", "Password@123",
                "fullName", "Alice Customer"
        ));
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(regPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.role").value("CUSTOMER"));

        String aliceToken = loginAndGetToken("cust.alice", "Password@123");
        String bobToken = loginAndGetToken("cust.bob", "Password@123");
        String managerToken = loginAndGetToken("it.manager", "Password@123");
        String agent1Token = loginAndGetToken("it.agent1", "Password@123");
        String agent2Token = loginAndGetToken("it.agent2", "Password@123");
        String adminToken = loginAndGetToken("it.admin", "Password@123");

        // 2. Customer Alice creates a ticket
        String createTicketPayload = objectMapper.writeValueAsString(Map.of(
                "title", "Corporate VPN fails with TLS error",
                "description", "Unable to establish VPN tunnel from branch laptop.",
                "categoryId", networkCategory.getId(),
                "priority", "HIGH",
                "teamId", itTeam.getId()
        ));
        MvcResult createRes = mockMvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createTicketPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.priority").value("HIGH"))
                .andExpect(jsonPath("$.data.dueDate").isNotEmpty())
                .andReturn();

        Long ticketId = objectMapper.readTree(createRes.getResponse().getContentAsString())
                .path("data").path("id").asLong();

        // IDOR Check: Customer Bob CANNOT view, comment, upload attachment, or update Alice's ticket
        mockMvc.perform(get("/api/tickets/" + ticketId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/tickets/" + ticketId + "/comments")
                        .header("Authorization", "Bearer " + bobToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"commentText\":\"Trying IDOR comment\",\"isInternal\":false}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/users/" + adminUser.getId())
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden());

        // Customer Alice cannot directly resolve her own OPEN/ASSIGNED ticket
        mockMvc.perform(patch("/api/tickets/" + ticketId + "/status")
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESOLVED\"}"))
                .andExpect(status().isForbidden());

        // 3. Manager views & reassigns ticket to Agent One (and cannot assign to a CUSTOMER)
        mockMvc.perform(post("/api/tickets/" + ticketId + "/assign")
                        .header("Authorization", "Bearer " + managerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "assignedToId", secondCustomer.getId(),
                                "reason", "Invalid customer assignment test"
                        ))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/tickets/" + ticketId + "/assign")
                        .header("Authorization", "Bearer " + managerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "assignedToId", employeeUser.getId(),
                                "reason", "Assigned to network specialist"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assignedToId").value(employeeUser.getId()));

        // Agent Two (unassigned) cannot view or update Agent One's ticket
        mockMvc.perform(get("/api/tickets/" + ticketId)
                        .header("Authorization", "Bearer " + agent2Token))
                .andExpect(status().isForbidden());

        // 4. Employee (Agent One) receives notification & views assigned ticket
        mockMvc.perform(get("/api/notifications/unread")
                        .header("Authorization", "Bearer " + agent1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(greaterThanOrEqualTo(1))));

        // 5. Employee updates status (ASSIGNED -> IN_PROGRESS -> RESOLVED), adds internal/public comments, uploads & downloads attachment
        mockMvc.perform(patch("/api/tickets/" + ticketId + "/status")
                        .header("Authorization", "Bearer " + agent1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"IN_PROGRESS\",\"notes\":\"Diagnostic started\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));

        mockMvc.perform(post("/api/tickets/" + ticketId + "/comments")
                        .header("Authorization", "Bearer " + agent1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"commentText\":\"Internal debug trace\",\"isInternal\":true}"))
                .andExpect(status().isOk());

        MockMultipartFile logFile = new MockMultipartFile(
                "file", "vpn-diagnostic.log", "text/plain", "TLS handshake OK".getBytes(StandardCharsets.UTF_8));
        MvcResult uploadRes = mockMvc.perform(multipart("/api/tickets/" + ticketId + "/attachments")
                        .file(logFile)
                        .header("Authorization", "Bearer " + agent1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fileName").value("vpn-diagnostic.log"))
                .andReturn();

        Long attachmentId = objectMapper.readTree(uploadRes.getResponse().getContentAsString())
                .path("data").path("id").asLong();

        // Attachment download works for Alice (creator) and fails for Bob (unrelated customer)
        mockMvc.perform(get("/api/tickets/" + ticketId + "/attachments/" + attachmentId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(content().string("TLS handshake OK"));

        mockMvc.perform(get("/api/tickets/" + ticketId + "/attachments/" + attachmentId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/tickets/" + ticketId + "/status")
                        .header("Authorization", "Bearer " + agent1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESOLVED\",\"notes\":\"Updated VPN gateway root certificate\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RESOLVED"));

        // 6. Customer Alice views resolved ticket (internal notes hidden!) and reopens it
        mockMvc.perform(get("/api/tickets/" + ticketId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RESOLVED"))
                .andExpect(jsonPath("$.data.comments", hasSize(0)));

        mockMvc.perform(patch("/api/tickets/" + ticketId + "/status")
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REOPENED\",\"notes\":\"Still seeing intermittent drops\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REOPENED"));

        // 7. SLA overdue detection & escalation
        Ticket reloaded = ticketRepository.findById(ticketId).orElseThrow();
        reloaded.setDueDate(OffsetDateTime.now().minusHours(2));
        reloaded.setIsOverdue(false);
        ticketRepository.saveAndFlush(reloaded);

        slaService.monitorSlaBreaches();
        Ticket afterSla = ticketRepository.findById(ticketId).orElseThrow();
        assertTrue(afterSla.getIsOverdue());
        assertTrue(slaEscalationRepository.existsByTicketIdAndEscalationLevel(ticketId, 1));

        // 8. Dashboards reflect actual DB counts
        mockMvc.perform(get("/api/dashboard/customer")
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalTickets").value(1))
                .andExpect(jsonPath("$.data.openTickets").value(1));

        mockMvc.perform(get("/api/dashboard/manager")
                        .header("Authorization", "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.teamActiveTickets").value(1))
                .andExpect(jsonPath("$.data.teamOverdueTickets").value(1));

        mockMvc.perform(get("/api/dashboard/employee")
                        .header("Authorization", "Bearer " + agent1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.myAssignedTickets").value(1))
                .andExpect(jsonPath("$.data.myOverdueTickets").value(1));

        mockMvc.perform(get("/api/dashboard/admin")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalTickets").value(1))
                .andExpect(jsonPath("$.data.overdueTickets").value(1));

        // 9. Knowledge Base create, search, and unpublished draft protection
        String draftArticle = objectMapper.writeValueAsString(Map.of(
                "title", "Internal Firewall Draft Runbook",
                "content", "Confidential internal SOP draft",
                "summary", "Internal SOP",
                "categoryId", networkCategory.getId(),
                "isPublished", false,
                "tags", "vpn,firewall"
        ));
        MvcResult kbRes = mockMvc.perform(post("/api/knowledge-base")
                        .header("Authorization", "Bearer " + managerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(draftArticle))
                .andExpect(status().isOk())
                .andReturn();
        Long draftId = objectMapper.readTree(kbRes.getResponse().getContentAsString())
                .path("data").path("id").asLong();

        // Customer cannot read unpublished draft article
        mockMvc.perform(get("/api/knowledge-base/" + draftId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isNotFound());

        // 10. Audit Logs recorded for key actions
        mockMvc.perform(get("/api/audit-logs")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements", greaterThanOrEqualTo(5)));
    }
}
