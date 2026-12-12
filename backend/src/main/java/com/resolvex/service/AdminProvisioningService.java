package com.resolvex.service;

import com.resolvex.entity.BootstrapLock;
import com.resolvex.entity.Role;
import com.resolvex.entity.User;
import com.resolvex.enums.RoleName;
import com.resolvex.exception.BadRequestException;
import com.resolvex.repository.BootstrapLockRepository;
import com.resolvex.repository.RoleRepository;
import com.resolvex.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

@Service
public class AdminProvisioningService {

    private static final Logger logger = LoggerFactory.getLogger(AdminProvisioningService.class);
    private static final int MIN_ADMIN_PASSWORD_LENGTH = 12;
    public static final String ADMIN_LOCK_KEY = "INITIAL_ADMIN_PROVISION";

    public enum ProvisionResult {
        CREATED,
        ALREADY_EXISTS,
        SKIPPED_NOT_CONFIGURED
    }

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final BootstrapLockRepository bootstrapLockRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate writeNewTxTemplate;
    private final TransactionTemplate readNewTxTemplate;

    @Autowired
    public AdminProvisioningService(UserRepository userRepository,
                                    RoleRepository roleRepository,
                                    BootstrapLockRepository bootstrapLockRepository,
                                    PasswordEncoder passwordEncoder,
                                    AuditService auditService,
                                    PlatformTransactionManager transactionManager) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.bootstrapLockRepository = bootstrapLockRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.writeNewTxTemplate = new TransactionTemplate(transactionManager);
        this.writeNewTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readNewTxTemplate = new TransactionTemplate(transactionManager);
        this.readNewTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readNewTxTemplate.setReadOnly(true);
    }

    /**
     * Provisions an initial active administrator account ONLY when zero active ADMIN accounts
     * exist in the database and explicit strong credentials are supplied.
     * Serialized across multiple JVM / container instances via a database-level PESSIMISTIC_WRITE
     * (SELECT ... FOR UPDATE) lock on the singleton bootstrap_locks row held until commit or rollback.
     * Inactive/legacy ADMIN rows do not block provisioning and are never reactivated.
     */
    public ProvisionResult provisionInitialAdmin(String username, String email, String rawPassword, String fullName) {
        ensureBootstrapLockRowExists();

        try {
            ProvisionResult result = transactionTemplate.execute(status -> {
                // Acquire exclusive database row lock before reading or modifying admin state.
                // Held until this transaction commits or rolls back, serializing all instances.
                bootstrapLockRepository.findByLockKeyForUpdate(ADMIN_LOCK_KEY)
                        .orElseThrow(() -> new IllegalStateException(
                                "Singleton bootstrap lock record missing: " + ADMIN_LOCK_KEY));

                if (userRepository.countByRoleNameAndActiveTrue(RoleName.ADMIN) > 0) {
                    return ProvisionResult.ALREADY_EXISTS;
                }

                boolean hasUsername = StringUtils.hasText(username);
                boolean hasEmail = StringUtils.hasText(email);
                boolean hasPassword = StringUtils.hasText(rawPassword);

                if (!hasUsername && !hasEmail && !hasPassword) {
                    logger.warn(
                            "No active ADMIN user exists in the database and APP_BOOTSTRAP_ADMIN_* credentials are not set. " +
                            "Public registration provisions CUSTOMER accounts only. To create the initial administrator, " +
                            "supply APP_BOOTSTRAP_ADMIN_USERNAME, APP_BOOTSTRAP_ADMIN_EMAIL, and APP_BOOTSTRAP_ADMIN_PASSWORD " +
                            "(minimum {} characters with mixed case, digit, and symbol).",
                            MIN_ADMIN_PASSWORD_LENGTH
                    );
                    return ProvisionResult.SKIPPED_NOT_CONFIGURED;
                }

                if (!hasUsername || !hasEmail || !hasPassword) {
                    throw new IllegalStateException(
                            "Incomplete initial administrator provisioning configuration: username, email, and password must all be set."
                    );
                }

                validateStrongAdminPassword(rawPassword);

                String cleanUsername = username.trim();
                String cleanEmail = email.trim().toLowerCase();
                String cleanFullName = StringUtils.hasText(fullName) ? fullName.trim() : "System Administrator";

                if (Boolean.TRUE.equals(userRepository.existsByUsername(cleanUsername))) {
                    throw new BadRequestException("Bootstrap administrator username is already taken: " + cleanUsername);
                }
                if (Boolean.TRUE.equals(userRepository.existsByEmail(cleanEmail))) {
                    throw new BadRequestException("Bootstrap administrator email is already registered: " + cleanEmail);
                }

                Role adminRole = roleRepository.findByName(RoleName.ADMIN)
                        .orElseGet(() -> roleRepository.save(new Role(RoleName.ADMIN, "System Administrator")));

                User admin = new User(
                        cleanUsername,
                        cleanEmail,
                        passwordEncoder.encode(rawPassword),
                        cleanFullName,
                        adminRole
                );
                admin.setActive(true);
                User saved = userRepository.saveAndFlush(admin);

                auditService.logAction(
                        saved,
                        saved.getUsername(),
                        "ADMIN_BOOTSTRAP",
                        "USER",
                        saved.getId(),
                        "Initial administrator provisioned via secure bootstrap mechanism",
                        "SYSTEM"
                );

                return ProvisionResult.CREATED;
            });

            if (result == ProvisionResult.CREATED && StringUtils.hasText(username)) {
                logger.info("Initial administrator '{}' provisioned successfully. Remove bootstrap env vars after initial setup.", username.trim());
            }
            return result != null ? result : ProvisionResult.ALREADY_EXISTS;
        } catch (DataIntegrityViolationException ex) {
            Long activeAdmins = readNewTxTemplate.execute(s -> userRepository.countByRoleNameAndActiveTrue(RoleName.ADMIN));
            if (activeAdmins != null && activeAdmins > 0) {
                logger.info("Concurrent administrator provisioning detected; an active administrator already exists.");
                return ProvisionResult.ALREADY_EXISTS;
            }
            throw new BadRequestException("Bootstrap administrator username or email conflicts with an existing account");
        }
    }

    /**
     * In production, Flyway V5 inserts the singleton row ahead of startup.
     * In profiles where Flyway is disabled (local/test H2), initialize the row idempotently
     * in an isolated REQUIRES_NEW transaction so concurrent initializers tolerate races safely.
     */
    private void ensureBootstrapLockRowExists() {
        Boolean exists = readNewTxTemplate.execute(s -> bootstrapLockRepository.existsById(ADMIN_LOCK_KEY));
        if (Boolean.TRUE.equals(exists)) {
            return;
        }
        try {
            writeNewTxTemplate.executeWithoutResult(status ->
                    bootstrapLockRepository.saveAndFlush(new BootstrapLock(ADMIN_LOCK_KEY)));
        } catch (DataIntegrityViolationException ignored) {
            // Another concurrent caller/instance committed the singleton lock row first.
        }
    }

    private void validateStrongAdminPassword(String password) {
        if (password.length() < MIN_ADMIN_PASSWORD_LENGTH) {
            throw new IllegalStateException(
                    "Initial administrator password must be at least " + MIN_ADMIN_PASSWORD_LENGTH + " characters long."
            );
        }
        if ("password@123".equalsIgnoreCase(password.trim())) {
            throw new IllegalStateException(
                    "Refusing to provision initial administrator with the publicly known demo password."
            );
        }
        boolean hasUpper = password.chars().anyMatch(Character::isUpperCase);
        boolean hasLower = password.chars().anyMatch(Character::isLowerCase);
        boolean hasDigit = password.chars().anyMatch(Character::isDigit);
        boolean hasSpecial = password.chars().anyMatch(ch -> !Character.isLetterOrDigit(ch));
        if (!hasUpper || !hasLower || !hasDigit || !hasSpecial) {
            throw new IllegalStateException(
                    "Initial administrator password must include uppercase, lowercase, digit, and special characters."
            );
        }
    }
}
