package com.dsgp.beneficiary.security;

import com.dsgp.authentication.security.JwtAuthenticationFilter;
import com.dsgp.authentication.security.JwtService;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * Security configuration for the DSGP platform.
 *
 * <p>Registers stateless JWT authentication via {@link JwtAuthenticationFilter}
 * alongside JSON 401/403 handlers. Enforcement of authenticated routes is gated
 * by {@code app.security.require-authentication} during the Stage 1D-2 transition
 * until frontend clients attach {@code Authorization: Bearer} headers.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
public class SecurityConfig {

    private final JwtService jwtService;
    private final ObjectMapper objectMapper;
    private final boolean requireAuthentication;

    @Autowired(required = false)
    private BeneficiaryRepository beneficiaryRepository;

    @Value("${app.cors.allowed-origins:http://localhost:5173,http://localhost:5174}")
    private String allowedOrigins = "http://localhost:5173,http://localhost:5174";

    public SecurityConfig(
            JwtService jwtService,
            ObjectMapper objectMapper,
            @Value("${app.security.require-authentication:true}") boolean requireAuthentication) {
        this.jwtService = jwtService;
        this.objectMapper = objectMapper;
        this.requireAuthentication = requireAuthentication;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(new RestAuthenticationEntryPoint(objectMapper))
                        .accessDeniedHandler(new RestAccessDeniedHandler(objectMapper))
                )
                .authorizeHttpRequests(auth -> {
                    if (requireAuthentication) {
                        String[] allOfficers = {
                                "FIELD_OFFICER",
                                "DISTRICT_OFFICER",
                                "FINANCE_APPROVER",
                                "ADMIN"
                        };

                        auth
                                // Public endpoints
                                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                                .requestMatchers("/auth/**").permitAll()
                                .requestMatchers(HttpMethod.POST, "/beneficiaries").permitAll()
                                .requestMatchers(HttpMethod.GET, "/locations/**").permitAll()
                                .requestMatchers(HttpMethod.GET, "/schemes", "/schemes/{id:[0-9]+}").permitAll()
                                .requestMatchers(HttpMethod.GET, "/public/tracking/*").permitAll()
                                .requestMatchers("/actuator/health", "/actuator/info", "/error").permitAll()

                                // ADMIN only
                                .requestMatchers("/admin/officers/**").hasRole("ADMIN")
                                .requestMatchers("/admin/budgets/**").hasRole("ADMIN")
                                .requestMatchers(HttpMethod.GET, "/schemes/admin/all").hasRole("ADMIN")
                                .requestMatchers(HttpMethod.POST, "/schemes").hasRole("ADMIN")
                                .requestMatchers(HttpMethod.PUT, "/schemes/**").hasRole("ADMIN")
                                .requestMatchers(HttpMethod.DELETE, "/schemes/**").hasRole("ADMIN")
                                .requestMatchers(HttpMethod.DELETE, "/beneficiaries/*").hasRole("ADMIN")

                                // ADMIN, FINANCE_APPROVER, DISTRICT_OFFICER
                                .requestMatchers("/audit-logs/**").hasAnyRole("ADMIN", "FINANCE_APPROVER", "DISTRICT_OFFICER")
                                .requestMatchers("/disbursements/analytics/**").hasAnyRole("ADMIN", "FINANCE_APPROVER", "DISTRICT_OFFICER")

                                // FIELD_OFFICER
                                .requestMatchers(HttpMethod.POST,
                                        "/verification/applications/*/start",
                                        "/verification/applications/*/field-approve",
                                        "/verification/applications/*/field-reject",
                                        "/verification/applications/*/escalate",
                                        "/verification/applications/*/request-correction"
                                ).hasRole("FIELD_OFFICER")

                                // DISTRICT_OFFICER
                                .requestMatchers(HttpMethod.POST,
                                        "/verification/applications/*/district-approve",
                                        "/verification/applications/*/district-reject"
                                ).hasRole("DISTRICT_OFFICER")

                                // FINANCE_APPROVER
                                .requestMatchers(HttpMethod.GET,
                                        "/disbursements/stages/pending-documents"
                                ).hasRole("FINANCE_APPROVER")
                                .requestMatchers(HttpMethod.POST,
                                        "/verification/applications/*/finance-approve",
                                        "/verification/applications/*/finance-reject",
                                        "/disbursements/application/*/plan",
                                        "/disbursements/*/stages"
                                ).hasRole("FINANCE_APPROVER")
                                .requestMatchers(HttpMethod.PUT,
                                        "/disbursements/stages/*/verify",
                                        "/disbursements/stages/*/release",
                                        "/disbursements/stages/*/compliance"
                                ).hasRole("FINANCE_APPROVER")

                                // BENEFICIARY
                                .requestMatchers(HttpMethod.POST,
                                        "/verification/applications/*/resubmit"
                                ).hasRole("BENEFICIARY")

                                // Officer-only endpoints
                                .requestMatchers(HttpMethod.GET,
                                        "/applications",
                                        "/applications/all",
                                        "/beneficiaries",
                                        "/eligibility/scheme/*",
                                        "/verification/applications/*/criteria"
                                ).hasAnyRole(allOfficers)
                                .requestMatchers(HttpMethod.PATCH,
                                        "/verification/applications/*/criteria/*"
                                ).hasAnyRole("FIELD_OFFICER", "DISTRICT_OFFICER", "FINANCE_APPROVER")
                                .requestMatchers(HttpMethod.PATCH,
                                        "/beneficiaries/*/verify-identity"
                                ).hasAnyRole("FIELD_OFFICER", "DISTRICT_OFFICER", "ADMIN")
                                .requestMatchers(HttpMethod.POST, "/notifications").hasAnyRole(allOfficers)

                                // Everything else (including GET /verification/applications/{id}) requires authentication
                                .anyRequest().authenticated();
                    } else {
                        auth.anyRequest().permitAll();
                    }
                })
                .addFilterBefore(
                        new JwtAuthenticationFilter(jwtService, beneficiaryRepository),
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }

    /**
     * CORS configuration for the DSGP frontend.
     *
     * <p>Reads allowed origins from {@code app.cors.allowed-origins}
     * (comma-separated, trimmed, empty entries ignored).
     *
     * @return CORS configuration source
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();

        configuration.setAllowedOrigins(parseAllowedOrigins(allowedOrigins));

        configuration.setAllowedMethods(
                Arrays.asList(
                        "GET",
                        "POST",
                        "PUT",
                        "DELETE",
                        "PATCH",
                        "OPTIONS"
                )
        );

        configuration.setAllowedHeaders(
                Arrays.asList("*")
        );

        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source =
                new UrlBasedCorsConfigurationSource();

        source.registerCorsConfiguration("/**", configuration);

        return source;
    }

    static List<String> parseAllowedOrigins(String rawOrigins) {
        if (rawOrigins == null || rawOrigins.isBlank()) {
            return List.of();
        }
        return Arrays.stream(rawOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .distinct()
                .toList();
    }

    /**
     * BCrypt password encoder bean — used for hashing user passwords.
     *
     * <p>Strength factor defaults to 10 (computationally appropriate for production).
     *
     * @return a {@link BCryptPasswordEncoder} instance
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}