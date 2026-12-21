package com.dsgp.authentication.config;

import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.entity.OfficerRole;
import com.dsgp.authentication.repository.OfficerRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Provisions the initial {@code ADMIN} account on a fresh database when
 * {@code app.bootstrap.admin.password} ({@code ADMIN_BOOTSTRAP_PASSWORD}) is
 * supplied via environment configuration.
 *
 * <p>No hardcoded fallback password exists, and credentials are never printed
 * to stdout or application logs.
 */
@Component
@Slf4j
public class AdminAccountInitializer implements CommandLineRunner {

    private final OfficerRepository officerRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${app.bootstrap.admin.username:admin}")
    private String adminUsername = "admin";

    @Value("${app.bootstrap.admin.email:admin@dsgp.gov.in}")
    private String adminEmail = "admin@dsgp.gov.in";

    @Value("${app.bootstrap.admin.full-name:System Administrator}")
    private String adminFullName = "System Administrator";

    @Value("${app.bootstrap.admin.password:}")
    private String adminBootstrapPassword = "";

    public AdminAccountInitializer(
            OfficerRepository officerRepository,
            PasswordEncoder passwordEncoder) {

        this.officerRepository = officerRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(String... args) {

        if (officerRepository.existsByUsername(adminUsername)) {
            log.info("Initial ADMIN account '{}' already exists.", adminUsername);
            return;
        }

        if (adminBootstrapPassword == null || adminBootstrapPassword.isBlank()) {
            log.warn(
                    "Initial ADMIN bootstrap skipped: configure ADMIN_BOOTSTRAP_PASSWORD "
                            + "(app.bootstrap.admin.password) to provision the initial admin account."
            );
            return;
        }

        Officer admin = Officer.builder()
                .username(adminUsername)
                .password(passwordEncoder.encode(adminBootstrapPassword))
                .fullName(adminFullName)
                .email(adminEmail)
                .role(OfficerRole.ADMIN)
                .district(null)
                .active(true)
                .build();

        officerRepository.save(admin);

        log.info(
                "Initial ADMIN account provisioned cleanly: username={}, role={}",
                adminUsername,
                OfficerRole.ADMIN
        );
    }
}