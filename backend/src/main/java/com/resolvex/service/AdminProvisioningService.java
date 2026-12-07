package com.resolvex.service;

import com.resolvex.entity.Role;
import com.resolvex.entity.User;
import com.resolvex.enums.RoleName;
import com.resolvex.exception.BadRequestException;
import com.resolvex.repository.RoleRepository;
import com.resolvex.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class AdminProvisioningService {

    private static final Logger logger = LoggerFactory.getLogger(AdminProvisioningService.class);
    private static final int MIN_ADMIN_PASSWORD_LENGTH = 12;

    public enum ProvisionResult {
        CREATED,
        ALREADY_EXISTS,
        SKIPPED_NOT_CONFIGURED
    }

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public AdminProvisioningService(UserRepository userRepository,
                                    RoleRepository roleRepository,
                                    PasswordEncoder passwordEncoder,
                                    AuditService auditService) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    /**
     * Provisions the initial administrator account ONLY when zero ADMIN accounts exist in the database
     * and explicit environment/CLI credentials are supplied.
     * Never creates a default password and becomes a permanent no-op once any ADMIN exists.
     */
    @Transactional
    public ProvisionResult provisionInitialAdmin(String username, String email, String rawPassword, String fullName) {
        if (userRepository.countByRoleName(RoleName.ADMIN) > 0) {
            return ProvisionResult.ALREADY_EXISTS;
        }

        boolean hasUsername = StringUtils.hasText(username);
        boolean hasEmail = StringUtils.hasText(email);
        boolean hasPassword = StringUtils.hasText(rawPassword);

        if (!hasUsername && !hasEmail && !hasPassword) {
            logger.warn(
                    "No ADMIN user exists in the database and APP_BOOTSTRAP_ADMIN_* credentials are not set. " +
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

        if (userRepository.existsByUsername(cleanUsername)) {
            throw new BadRequestException("Bootstrap administrator username is already taken: " + cleanUsername);
        }
        if (userRepository.existsByEmail(cleanEmail)) {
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
        User saved = userRepository.save(admin);

        auditService.logAction(
                saved,
                saved.getUsername(),
                "ADMIN_BOOTSTRAP",
                "USER",
                saved.getId(),
                "Initial administrator provisioned via secure bootstrap mechanism",
                "SYSTEM"
        );

        logger.info("Initial administrator '{}' provisioned successfully. Remove bootstrap env vars after initial setup.", cleanUsername);
        return ProvisionResult.CREATED;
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
