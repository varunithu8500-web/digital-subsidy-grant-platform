package com.dsgp.authentication.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.entity.OfficerRole;
import com.dsgp.authentication.repository.OfficerRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
@DisplayName("AdminAccountInitializer")
class AdminAccountInitializerTest {

    @Mock
    private OfficerRepository officerRepository;

    @Spy
    private PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);

    @InjectMocks
    private AdminAccountInitializer initializer;

    private Logger logger;
    private Level previousLevel;
    private ListAppender<ILoggingEvent> listAppender;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(initializer, "adminUsername", "admin");
        ReflectionTestUtils.setField(initializer, "adminEmail", "admin@dsgp.gov.in");
        ReflectionTestUtils.setField(initializer, "adminFullName", "System Administrator");
        ReflectionTestUtils.setField(initializer, "adminBootstrapPassword", "");

        logger = (Logger) LoggerFactory.getLogger(AdminAccountInitializer.class);
        previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        listAppender = new ListAppender<>();
        listAppender.start();
        logger.addAppender(listAppender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(listAppender);
        logger.setLevel(previousLevel);
    }

    @Test
    @DisplayName("skips provisioning cleanly when bootstrap password is blank (no hardcoded fallback)")
    void run_missingBootstrapPassword_skipsSafely() {
        given(officerRepository.existsByUsername("admin")).willReturn(false);

        initializer.run();

        then(officerRepository).should(never()).save(any());
        assertThat(listAppender.list)
                .anySatisfy(event -> {
                    assertThat(event.getLevel()).isEqualTo(Level.WARN);
                    assertThat(event.getFormattedMessage()).contains("ADMIN_BOOTSTRAP_PASSWORD");
                });
    }

    @Test
    @DisplayName("skips provisioning cleanly when bootstrap password is whitespace only")
    void run_whitespaceBootstrapPassword_skipsSafely() {
        ReflectionTestUtils.setField(initializer, "adminBootstrapPassword", "   ");
        given(officerRepository.existsByUsername("admin")).willReturn(false);

        initializer.run();

        then(officerRepository).should(never()).save(any());
    }

    @Test
    @DisplayName("skips provisioning when initial admin account already exists")
    void run_existingAdmin_skipsWithoutSaving() {
        ReflectionTestUtils.setField(initializer, "adminBootstrapPassword", "Configured-Bootstrap-99!");
        given(officerRepository.existsByUsername("admin")).willReturn(true);

        initializer.run();

        then(officerRepository).should(never()).save(any());
    }

    @Test
    @DisplayName("encodes configured bootstrap password before persistence and never logs plaintext")
    void run_configuredBootstrapPassword_encodesAndDoesNotLogPlaintext() {
        String configuredSecret = "Configured-Bootstrap-99!";
        ReflectionTestUtils.setField(initializer, "adminBootstrapPassword", configuredSecret);
        given(officerRepository.existsByUsername("admin")).willReturn(false);
        given(officerRepository.save(any(Officer.class))).willAnswer(inv -> inv.getArgument(0));

        initializer.run();

        ArgumentCaptor<Officer> captor = ArgumentCaptor.forClass(Officer.class);
        then(officerRepository).should().save(captor.capture());

        Officer saved = captor.getValue();
        assertThat(saved.getUsername()).isEqualTo("admin");
        assertThat(saved.getEmail()).isEqualTo("admin@dsgp.gov.in");
        assertThat(saved.getFullName()).isEqualTo("System Administrator");
        assertThat(saved.getRole()).isEqualTo(OfficerRole.ADMIN);
        assertThat(saved.isActive()).isTrue();
        assertThat(saved.getPassword())
                .isNotEqualTo(configuredSecret)
                .startsWith("$2");
        assertThat(passwordEncoder.matches(configuredSecret, saved.getPassword())).isTrue();

        assertThat(listAppender.list)
                .isNotEmpty()
                .allSatisfy(event ->
                        assertThat(event.getFormattedMessage()).doesNotContain(configuredSecret)
                );
    }
}
