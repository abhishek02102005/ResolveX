package com.resolvex.config;

import com.resolvex.entity.User;
import com.resolvex.repository.UserRepository;
import com.resolvex.service.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Production safeguard: ensures no demo account retaining the publicly documented
 * demo password ('Password@123') remains active outside local/test profiles.
 * Never deletes records and never touches accounts whose passwords were changed.
 */
@Component
@Profile("!local & !test")
@Order(0)
public class ProductionSecurityGuard implements ApplicationRunner {

    private static final Logger logger = LoggerFactory.getLogger(ProductionSecurityGuard.class);
    private static final String KNOWN_DEMO_PASSWORD = "Password@123";
    private static final List<String> DEMO_USERNAMES = List.of(
            "admin", "manager.it", "manager.ops",
            "tech.john", "tech.sarah", "tech.alex", "tech.emma", "tech.michael",
            "customer.alice", "customer.bob", "customer.charlie"
    );

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public ProductionSecurityGuard(UserRepository userRepository,
                                   PasswordEncoder passwordEncoder,
                                   AuditService auditService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        deactivateActiveDemoAccounts();
    }

    public int deactivateActiveDemoAccounts() {
        List<User> candidates = userRepository.findByUsernameInAndActiveTrue(DEMO_USERNAMES);
        int deactivatedCount = 0;

        for (User user : candidates) {
            if (passwordEncoder.matches(KNOWN_DEMO_PASSWORD, user.getPasswordHash())) {
                user.setActive(false);
                userRepository.save(user);
                deactivatedCount++;
                logger.warn("Security Guard: deactivated demo account '{}' because it retained the public demo password.",
                        user.getUsername());
                auditService.logAction(
                        null,
                        "SYSTEM_SECURITY_GUARD",
                        "DEACTIVATE_DEMO_ACCOUNT",
                        "USER",
                        user.getId(),
                        "Automatically deactivated legacy demo account @" + user.getUsername() + " in non-local environment",
                        "SYSTEM"
                );
            }
        }
        return deactivatedCount;
    }
}
