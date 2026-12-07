package com.resolvex;

import com.resolvex.config.DataSeeder;
import com.resolvex.config.ProductionSecurityGuard;
import com.resolvex.entity.Role;
import com.resolvex.entity.User;
import com.resolvex.enums.RoleName;
import com.resolvex.repository.AuditLogRepository;
import com.resolvex.repository.RoleRepository;
import com.resolvex.repository.UserRepository;
import com.resolvex.service.AdminProvisioningService;
import com.resolvex.service.AuditService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
public class ProductionSecurityAndProvisioningTest {

    @Autowired private AdminProvisioningService adminProvisioningService;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AuditService auditService;
    @Autowired private AuditLogRepository auditLogRepository;

    @Test
    @DisplayName("Initial admin provisioning must skip without creating a default password when env vars are unset")
    void provisioningSkipsWhenUnconfiguredAndZeroAdminsExist() {
        assertEquals(0, userRepository.countByRoleName(RoleName.ADMIN));

        AdminProvisioningService.ProvisionResult result =
                adminProvisioningService.provisionInitialAdmin("", "", "", "System Admin");

        assertEquals(AdminProvisioningService.ProvisionResult.SKIPPED_NOT_CONFIGURED, result);
        assertEquals(0, userRepository.countByRoleName(RoleName.ADMIN));
    }

    @Test
    @DisplayName("Initial admin provisioning must reject weak passwords and the public demo password")
    void provisioningRejectsWeakAndDemoPasswords() {
        assertThrows(IllegalStateException.class, () ->
                adminProvisioningService.provisionInitialAdmin("sysadmin", "sysadmin@example.com", "Password@123", "Sys Admin"));

        assertThrows(IllegalStateException.class, () ->
                adminProvisioningService.provisionInitialAdmin("sysadmin", "sysadmin@example.com", "Short1!", "Sys Admin"));

        assertThrows(IllegalStateException.class, () ->
                adminProvisioningService.provisionInitialAdmin("sysadmin", "sysadmin@example.com", "alllowercase123!", "Sys Admin"));

        assertEquals(0, userRepository.countByRoleName(RoleName.ADMIN));
    }

    @Test
    @DisplayName("Initial admin provisioning creates admin once with strong password and becomes no-op on subsequent runs")
    void provisioningCreatesAdminOnceAndIsIdempotent() {
        AdminProvisioningService.ProvisionResult first = adminProvisioningService.provisionInitialAdmin(
                "prod.sysadmin", "sysadmin@company.com", "Str0ng!ProdAdmin#2026", "Production Admin");

        assertEquals(AdminProvisioningService.ProvisionResult.CREATED, first);
        assertEquals(1, userRepository.countByRoleName(RoleName.ADMIN));

        User created = userRepository.findByUsername("prod.sysadmin").orElseThrow();
        assertTrue(created.getActive());
        assertTrue(passwordEncoder.matches("Str0ng!ProdAdmin#2026", created.getPasswordHash()));
        assertTrue(auditLogRepository.findAll().stream()
                .anyMatch(a -> "ADMIN_BOOTSTRAP".equals(a.getAction()) && "prod.sysadmin".equals(a.getUsername())));

        // Second call must NOT create a second admin or fail
        AdminProvisioningService.ProvisionResult second = adminProvisioningService.provisionInitialAdmin(
                "second.admin", "second@company.com", "An0ther!StrongPass#99", "Second Admin");

        assertEquals(AdminProvisioningService.ProvisionResult.ALREADY_EXISTS, second);
        assertEquals(1, userRepository.countByRoleName(RoleName.ADMIN));
        assertFalse(userRepository.existsByUsername("second.admin"));
    }

    @Test
    @DisplayName("ProductionSecurityGuard deactivates demo users retaining Password@123 but preserves rotated accounts")
    void productionGuardDeactivatesOnlyLegacyDemoPasswordAccounts() {
        Role adminRole = roleRepository.findByName(RoleName.ADMIN)
                .orElseGet(() -> roleRepository.save(new Role(RoleName.ADMIN, "Admin")));
        Role custRole = roleRepository.findByName(RoleName.CUSTOMER)
                .orElseGet(() -> roleRepository.save(new Role(RoleName.CUSTOMER, "Customer")));

        User legacyAdmin = new User("admin", "admin@resolvex.com", passwordEncoder.encode("Password@123"), "Demo Admin", adminRole);
        legacyAdmin.setActive(true);
        userRepository.save(legacyAdmin);

        User rotatedCustomer = new User("customer.alice", "customer.alice@acme.com", passwordEncoder.encode("Custom#Secret!2026"), "Rotated Alice", custRole);
        rotatedCustomer.setActive(true);
        userRepository.save(rotatedCustomer);

        ProductionSecurityGuard guard = new ProductionSecurityGuard(userRepository, passwordEncoder, auditService);
        int deactivated = guard.deactivateActiveDemoAccounts();

        assertEquals(1, deactivated);
        assertFalse(userRepository.findByUsername("admin").orElseThrow().getActive());
        assertTrue(userRepository.findByUsername("customer.alice").orElseThrow().getActive());
    }

    @Test
    @DisplayName("Migration layout check: production db/migration excludes V2 demo seed and DataSeeder is excluded from prod profile")
    void migrationAndProfileSafetyInvariants() {
        assertTrue(new ClassPathResource("db/migration/V1__init_schema.sql").exists());
        assertFalse(new ClassPathResource("db/migration/V2__seed_data.sql").exists(),
                "V2 demo seed SQL must NOT be inside production db/migration");
        assertTrue(new ClassPathResource("db/migration/V3__seed_reference_data.sql").exists());
        assertTrue(new ClassPathResource("db/migration/V4__disable_legacy_demo_accounts.sql").exists());
        assertTrue(new ClassPathResource("db/demo/demo_seed.sql").exists());

        Profile profileAnnotation = DataSeeder.class.getAnnotation(Profile.class);
        assertNotNull(profileAnnotation);
        assertArrayEquals(new String[]{"!prod"}, profileAnnotation.value());
    }
}
