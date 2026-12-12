package com.resolvex;

import com.resolvex.config.DataSeeder;
import com.resolvex.config.ProductionSecurityGuard;
import com.resolvex.entity.BootstrapLock;
import com.resolvex.entity.Role;
import com.resolvex.entity.User;
import com.resolvex.enums.RoleName;
import com.resolvex.exception.BadRequestException;
import com.resolvex.repository.AuditLogRepository;
import com.resolvex.repository.BootstrapLockRepository;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
public class ProductionSecurityAndProvisioningTest {

    private static final String LEGACY_DEMO_BCRYPT_HASH =
            "$2a$10$BeWETVXnL2Qe8D.OvnHl2eAJ0wVMsDAe/bBaKIBpWcYnitg9C9WeO";

    @Autowired private AdminProvisioningService adminProvisioningService;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private BootstrapLockRepository bootstrapLockRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AuditService auditService;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private AdminProvisioningService newIndependentServiceInstance() {
        return new AdminProvisioningService(
                userRepository,
                roleRepository,
                bootstrapLockRepository,
                passwordEncoder,
                auditService,
                transactionManager
        );
    }

    @Test
    @Transactional
    @DisplayName("Initial admin provisioning must skip without creating a default password when env vars are unset")
    void provisioningSkipsWhenUnconfiguredAndZeroAdminsExist() {
        assertEquals(0, userRepository.countByRoleNameAndActiveTrue(RoleName.ADMIN));

        AdminProvisioningService.ProvisionResult result =
                adminProvisioningService.provisionInitialAdmin("", "", "", "System Admin");

        assertEquals(AdminProvisioningService.ProvisionResult.SKIPPED_NOT_CONFIGURED, result);
        assertEquals(0, userRepository.countByRoleNameAndActiveTrue(RoleName.ADMIN));
    }

    @Test
    @Transactional
    @DisplayName("Initial admin provisioning must reject weak passwords and the public demo password")
    void provisioningRejectsWeakAndDemoPasswords() {
        assertThrows(IllegalStateException.class, () ->
                adminProvisioningService.provisionInitialAdmin("sysadmin", "sysadmin@example.com", "Password@123", "Sys Admin"));

        assertThrows(IllegalStateException.class, () ->
                adminProvisioningService.provisionInitialAdmin("sysadmin", "sysadmin@example.com", "Short1!", "Sys Admin"));

        assertThrows(IllegalStateException.class, () ->
                adminProvisioningService.provisionInitialAdmin("sysadmin", "sysadmin@example.com", "alllowercase123!", "Sys Admin"));

        assertEquals(0, userRepository.countByRoleNameAndActiveTrue(RoleName.ADMIN));
    }

    @Test
    @Transactional
    @DisplayName("Existing active administrator must prevent additional bootstrap provisioning")
    void activeAdminPreventsAdditionalBootstrapProvisioning() {
        Role adminRole = roleRepository.findByName(RoleName.ADMIN)
                .orElseGet(() -> roleRepository.save(new Role(RoleName.ADMIN, "Admin")));

        User existingActive = new User("existing.admin", "existing@company.com",
                passwordEncoder.encode("Ex1st!ngStrong#Admin2026"), "Existing Admin", adminRole);
        existingActive.setActive(true);
        userRepository.saveAndFlush(existingActive);

        AdminProvisioningService.ProvisionResult result = adminProvisioningService.provisionInitialAdmin(
                "another.admin", "another@company.com", "An0ther!Strong#Admin2026", "Another Admin");

        assertEquals(AdminProvisioningService.ProvisionResult.ALREADY_EXISTS, result);
        assertEquals(1, userRepository.countByRoleNameAndActiveTrue(RoleName.ADMIN));
        assertFalse(userRepository.existsByUsername("another.admin"));
    }

    @Test
    @Transactional
    @DisplayName("Upgrade scenario: deactivated legacy demo admin (after V4) allows provisioning new active admin without reactivating legacy admin")
    void existingUpgradeWithInactiveLegacyAdminAllowsNewProvisioning() {
        Role adminRole = roleRepository.findByName(RoleName.ADMIN)
                .orElseGet(() -> roleRepository.save(new Role(RoleName.ADMIN, "Admin")));

        // 1-3. Simulate V2 + V4 state: legacy 'admin' with old demo hash and active = false
        User legacyAdmin = new User("admin", "admin@resolvex.com", LEGACY_DEMO_BCRYPT_HASH, "Alexander Wright (Admin)", adminRole);
        legacyAdmin.setActive(false);
        userRepository.saveAndFlush(legacyAdmin);

        assertEquals(1, userRepository.countByRoleName(RoleName.ADMIN));
        assertEquals(0, userRepository.countByRoleNameAndActiveTrue(RoleName.ADMIN));

        // Reusing legacy 'admin' username must not reactivate or overwrite it
        assertThrows(BadRequestException.class, () ->
                adminProvisioningService.provisionInitialAdmin(
                        "admin", "new.admin@company.com", "Str0ng!ProdAdmin#2026", "New Admin"));

        // 4. Provision new administrator with strong distinct credentials
        AdminProvisioningService.ProvisionResult first = adminProvisioningService.provisionInitialAdmin(
                "prod.sysadmin", "sysadmin@company.com", "Str0ng!ProdAdmin#2026", "Production Admin");

        // 5 & 7. New admin created and active
        assertEquals(AdminProvisioningService.ProvisionResult.CREATED, first);
        User created = userRepository.findByUsername("prod.sysadmin").orElseThrow();
        assertTrue(created.getActive());
        assertEquals(RoleName.ADMIN, created.getRole().getName());
        assertTrue(passwordEncoder.matches("Str0ng!ProdAdmin#2026", created.getPasswordHash()));
        assertTrue(auditLogRepository.findAll().stream()
                .anyMatch(a -> "ADMIN_BOOTSTRAP".equals(a.getAction()) && "prod.sysadmin".equals(a.getUsername())));

        // 6. Legacy demo account remains inactive and untouched
        User legacyAfter = userRepository.findByUsername("admin").orElseThrow();
        assertFalse(legacyAfter.getActive(), "Legacy demo administrator must remain inactive");
        assertEquals(LEGACY_DEMO_BCRYPT_HASH, legacyAfter.getPasswordHash());
        assertEquals(1, userRepository.countByRoleNameAndActiveTrue(RoleName.ADMIN));
        assertEquals(2, userRepository.countByRoleName(RoleName.ADMIN));

        // 8. Second provisioning attempt must NOT create another administrator
        AdminProvisioningService.ProvisionResult second = adminProvisioningService.provisionInitialAdmin(
                "second.admin", "second@company.com", "An0ther!StrongPass#99", "Second Admin");

        assertEquals(AdminProvisioningService.ProvisionResult.ALREADY_EXISTS, second);
        assertEquals(1, userRepository.countByRoleNameAndActiveTrue(RoleName.ADMIN));
        assertFalse(userRepository.existsByUsername("second.admin"));
    }

    @Test
    @DisplayName("Concurrent provisioning across independent service instances with distinct credentials creates exactly one active admin")
    void concurrentProvisioningCreatesOnlyOneAdmin() throws Exception {
        int workers = 4;
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<AdminProvisioningService.ProvisionResult>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < workers; i++) {
                final int idx = i;
                // Distinct service instance per worker verifies database-level coordination (no shared JVM lock)
                final AdminProvisioningService workerService = newIndependentServiceInstance();
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return workerService.provisionInitialAdmin(
                            "concurrent.admin." + idx,
                            "concurrent." + idx + "@company.com",
                            "C0ncurrent!StrongAdmin#2026",
                            "Concurrent Admin " + idx
                    );
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            int createdCount = 0;
            int alreadyExistsCount = 0;
            for (Future<AdminProvisioningService.ProvisionResult> f : futures) {
                AdminProvisioningService.ProvisionResult res = f.get(10, TimeUnit.SECONDS);
                if (res == AdminProvisioningService.ProvisionResult.CREATED) createdCount++;
                if (res == AdminProvisioningService.ProvisionResult.ALREADY_EXISTS) alreadyExistsCount++;
            }

            assertEquals(1, createdCount);
            assertEquals(workers - 1, alreadyExistsCount);
            assertEquals(1, userRepository.countByRoleNameAndActiveTrue(RoleName.ADMIN));
        } finally {
            executor.shutdownNow();
            cleanupUsersByPrefix("concurrent.admin.");
        }
    }

    @Test
    @DisplayName("Database PESSIMISTIC_WRITE lock blocks competing instance transaction until commit, preventing duplicate admins with different credentials")
    void databaseLockSerializesIndependentInstancesAndPreventsDuplicateAdmins() throws Exception {
        // Ensure singleton lock row exists before racing two independent transactions
        if (!bootstrapLockRepository.existsById(AdminProvisioningService.ADMIN_LOCK_KEY)) {
            bootstrapLockRepository.saveAndFlush(new BootstrapLock(AdminProvisioningService.ADMIN_LOCK_KEY));
        }

        AdminProvisioningService instanceA = newIndependentServiceInstance();
        AdminProvisioningService instanceB = newIndependentServiceInstance();
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseCommit = new CountDownLatch(1);

        try {
            Future<AdminProvisioningService.ProvisionResult> futureA = executor.submit(() ->
                    txTemplate.execute(status -> {
                        // Hold the PESSIMISTIC_WRITE (SELECT ... FOR UPDATE) lock in transaction A
                        bootstrapLockRepository.findByLockKeyForUpdate(AdminProvisioningService.ADMIN_LOCK_KEY)
                                .orElseThrow();
                        lockAcquired.countDown();
                        try {
                            assertTrue(releaseCommit.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        return instanceA.provisionInitialAdmin(
                                "instance.a.admin",
                                "instance.a@company.com",
                                "InstA!Strong#ProdAdmin2026",
                                "Instance A Admin"
                        );
                    })
            );

            assertTrue(lockAcquired.await(5, TimeUnit.SECONDS));

            // Launch independent instance B with completely different username & email
            Future<AdminProvisioningService.ProvisionResult> futureB = executor.submit(() ->
                    instanceB.provisionInitialAdmin(
                            "instance.b.admin",
                            "instance.b@company.com",
                            "InstB!Strong#ProdAdmin2026",
                            "Instance B Admin"
                    )
            );

            // Instance B must still be blocked on the database lock while transaction A has not committed
            Thread.sleep(250);
            assertFalse(futureB.isDone(), "Competing instance must block on PESSIMISTIC_WRITE until transaction A commits");

            releaseCommit.countDown();

            assertEquals(AdminProvisioningService.ProvisionResult.CREATED, futureA.get(10, TimeUnit.SECONDS));
            assertEquals(AdminProvisioningService.ProvisionResult.ALREADY_EXISTS, futureB.get(10, TimeUnit.SECONDS));
            assertEquals(1, userRepository.countByRoleNameAndActiveTrue(RoleName.ADMIN));
            assertTrue(userRepository.existsByUsername("instance.a.admin"));
            assertFalse(userRepository.existsByUsername("instance.b.admin"));
        } finally {
            executor.shutdownNow();
            cleanupUsersByPrefix("instance.");
        }
    }

    @Test
    @DisplayName("Failed provisioning rolls back and releases the database lock so a subsequent instance can provision")
    void failedProvisioningReleasesDatabaseLockAndAllowsRecovery() throws Exception {
        Role customerRole = roleRepository.findByName(RoleName.CUSTOMER)
                .orElseGet(() -> roleRepository.save(new Role(RoleName.CUSTOMER, "Customer")));
        User existingCustomer = new User("taken.user", "taken@company.com",
                passwordEncoder.encode("Cust0mer!Strong#2026"), "Taken User", customerRole);
        existingCustomer.setActive(true);
        userRepository.saveAndFlush(existingCustomer);

        AdminProvisioningService failingInstance = newIndependentServiceInstance();
        AdminProvisioningService recoveryInstance = newIndependentServiceInstance();
        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            // Failure 1: colliding username inside transaction after acquiring lock -> rollback must release lock
            assertThrows(BadRequestException.class, () ->
                    failingInstance.provisionInitialAdmin(
                            "taken.user",
                            "fresh@company.com",
                            "Failing!Strong#Admin2026",
                            "Failing Admin"
                    )
            );

            // Failure 2: weak password validation failure inside transaction -> rollback must release lock
            assertThrows(IllegalStateException.class, () ->
                    failingInstance.provisionInitialAdmin(
                            "weak.admin",
                            "weak@company.com",
                            "short",
                            "Weak Admin"
                    )
            );

            // Separate thread + separate instance must acquire the released lock cleanly and provision
            Future<AdminProvisioningService.ProvisionResult> recoveryFuture = executor.submit(() ->
                    recoveryInstance.provisionInitialAdmin(
                            "recovered.admin",
                            "recovered@company.com",
                            "Rec0vered!Strong#Admin2026",
                            "Recovered Admin"
                    )
            );

            assertEquals(AdminProvisioningService.ProvisionResult.CREATED, recoveryFuture.get(10, TimeUnit.SECONDS));
            assertEquals(1, userRepository.countByRoleNameAndActiveTrue(RoleName.ADMIN));
            assertTrue(userRepository.findByUsername("recovered.admin").orElseThrow().getActive());
        } finally {
            executor.shutdownNow();
            cleanupUsersByPrefix("recovered.admin");
            cleanupUsersByPrefix("taken.user");
        }
    }

    private void cleanupUsersByPrefix(String usernamePrefix) {
        auditLogRepository.findAll().stream()
                .filter(a -> a.getUsername() != null && a.getUsername().startsWith(usernamePrefix))
                .forEach(auditLogRepository::delete);
        userRepository.findAll().stream()
                .filter(u -> u.getUsername().startsWith(usernamePrefix))
                .forEach(userRepository::delete);
    }

    @Test
    @Transactional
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
        assertTrue(new ClassPathResource("db/migration/V5__add_bootstrap_locks_table.sql").exists());
        assertTrue(new ClassPathResource("db/demo/demo_seed.sql").exists());

        Profile profileAnnotation = DataSeeder.class.getAnnotation(Profile.class);
        assertNotNull(profileAnnotation);
        assertArrayEquals(new String[]{"!prod"}, profileAnnotation.value());
    }
}
