package com.resolvex.config;

import com.resolvex.service.AdminProvisioningService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Profile("!test")
@Order(2)
public class AdminProvisioningRunner implements ApplicationRunner {

    private final AdminProvisioningService adminProvisioningService;
    private final ConfigurableApplicationContext applicationContext;

    @Value("${app.bootstrap-admin.username:}")
    private String bootstrapUsername;

    @Value("${app.bootstrap-admin.email:}")
    private String bootstrapEmail;

    @Value("${app.bootstrap-admin.password:}")
    private String bootstrapPassword;

    @Value("${app.bootstrap-admin.full-name:System Administrator}")
    private String bootstrapFullName;

    @Value("${resolvex.provision-admin-only:false}")
    private boolean provisionAdminOnly;

    public AdminProvisioningRunner(AdminProvisioningService adminProvisioningService,
                                   ConfigurableApplicationContext applicationContext) {
        this.adminProvisioningService = adminProvisioningService;
        this.applicationContext = applicationContext;
    }

    @Override
    public void run(ApplicationArguments args) {
        adminProvisioningService.provisionInitialAdmin(
                bootstrapUsername,
                bootstrapEmail,
                bootstrapPassword,
                bootstrapFullName
        );

        if (provisionAdminOnly) {
            int exitCode = SpringApplication.exit(applicationContext, () -> 0);
            System.exit(exitCode);
        }
    }
}
