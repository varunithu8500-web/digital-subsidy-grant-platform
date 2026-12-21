package com.dsgp.beneficiary.security;

import com.dsgp.GovernmentSchemeApplication;
import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.entity.OfficerRole;
import com.dsgp.authentication.security.DsgpUserPrincipal;
import com.dsgp.authentication.security.JwtAuthenticationFilter;
import com.dsgp.authentication.security.JwtService;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.config.ApiErrorResponse;
import com.dsgp.config.GlobalExceptionHandler;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.crypto.SecretKey;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests verifying {@link SecurityConfig}, {@link JwtAuthenticationFilter},
 * single-filter registration, stateless sessions, JSON 401/403 responses, and
 * {@code app.security.require-authentication} behavior.
 */
@DisplayName("SecurityConfig JWT integration")
class SecurityConfigJwtTest {

    @RestController
    static class SecurityProbeController {

        @PostMapping("/auth/probe")
        Map<String, Object> publicAuthProbe() {
            return Map.of("publicAuth", true);
        }

        @PostMapping("/beneficiaries")
        Map<String, Object> publicRegistrationProbe() {
            return Map.of("registered", true);
        }

        @GetMapping("/locations/states")
        Map<String, Object> publicLocationsProbe() {
            return Map.of("locations", true);
        }

        @GetMapping("/schemes")
        Map<String, Object> publicSchemesProbe() {
            return Map.of("schemes", true);
        }

        @GetMapping("/schemes/{id}")
        Map<String, Object> publicSchemeByIdProbe(@PathVariable Long id) {
            return Map.of("schemeId", id);
        }

        @GetMapping("/schemes/admin/all")
        Map<String, Object> protectedAdminSchemesProbe(@AuthenticationPrincipal DsgpUserPrincipal principal) {
            if (principal == null) {
                return Map.of("authenticated", false);
            }
            return Map.of(
                    "authenticated", true,
                    "userType", principal.getUserType(),
                    "userId", principal.getUserId(),
                    "subject", principal.getSubject(),
                    "role", principal.getRole(),
                    "authorities", principal.getAuthorities().stream().map(Object::toString).toList()
            );
        }

        @GetMapping("/probe/admin-only")
        @PreAuthorize("hasRole('ADMIN')")
        Map<String, Object> adminOnlyProbe() {
            return Map.of("admin", true);
        }
    }

    @Nested
    @WebMvcTest(controllers = SecurityProbeController.class)
    @Import({SecurityConfig.class, JwtService.class, GlobalExceptionHandler.class, ApiErrorResponse.class})
    @ContextConfiguration(classes = {
            GovernmentSchemeApplication.class,
            SecurityProbeController.class,
            SecurityConfig.class,
            JwtService.class,
            GlobalExceptionHandler.class,
            ApiErrorResponse.class
    })
    @ActiveProfiles("test")
    @TestPropertySource(properties = "app.security.require-authentication=true")
    @DisplayName("when app.security.require-authentication=true")
    class AuthenticationEnforced {

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private JwtService jwtService;

        @Autowired
        private ApplicationContext applicationContext;

        @Autowired
        private FilterChainProxy filterChainProxy;

        @Value("${app.jwt.secret}")
        private String jwtSecret;

        @Test
        @DisplayName("registers JwtAuthenticationFilter once in SecurityFilterChain and never as a standalone servlet filter bean")
        void filterRegistration_isSingleInsideSecurityChain() {
            assertThat(applicationContext.getBeansOfType(JwtAuthenticationFilter.class)).isEmpty();

            List<SecurityFilterChain> chains = filterChainProxy.getFilterChains();
            assertThat(chains).hasSize(1);
            long jwtFilterCount = chains.get(0).getFilters().stream()
                    .filter(JwtAuthenticationFilter.class::isInstance)
                    .count();
            assertThat(jwtFilterCount).isEqualTo(1L);
        }

        @Test
        @DisplayName("allows approved public endpoints without Authorization header")
        void publicEndpoints_accessibleWithoutToken() throws Exception {
            mockMvc.perform(post("/auth/probe"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.publicAuth").value(true));

            mockMvc.perform(post("/beneficiaries"))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/locations/states"))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/schemes"))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/schemes/42"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.schemeId").value(42));
        }

        @Test
        @DisplayName("rejects protected endpoints without Bearer token with JSON 401")
        void protectedEndpoint_withoutToken_returnsJson401() throws Exception {
            mockMvc.perform(get("/schemes/admin/all"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401))
                    .andExpect(jsonPath("$.error").value("Unauthorized"))
                    .andExpect(jsonPath("$.path").value("/schemes/admin/all"));
        }

        @Test
        @DisplayName("rejects invalid and expired Bearer tokens with JSON 401")
        void protectedEndpoint_withInvalidOrExpiredToken_returnsJson401() throws Exception {
            mockMvc.perform(get("/schemes/admin/all")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer malformed.token.here"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));

            SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(jwtSecret));
            String expired = Jwts.builder()
                    .subject("admin")
                    .claim("userType", "OFFICER")
                    .claim("userId", 1L)
                    .claim("role", "ADMIN")
                    .issuedAt(new Date(System.currentTimeMillis() - 120_000))
                    .expiration(new Date(System.currentTimeMillis() - 60_000))
                    .signWith(key, Jwts.SIG.HS256)
                    .compact();

            mockMvc.perform(get("/schemes/admin/all")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));
        }

        @Test
        @DisplayName("authenticates valid Bearer JWT into DsgpUserPrincipal without creating HTTP session")
        void protectedEndpoint_withValidToken_authenticatesStatelessly() throws Exception {
            Officer officer = Officer.builder()
                    .id(99L)
                    .username("admin")
                    .role(OfficerRole.ADMIN)
                    .build();
            String token = jwtService.generateOfficerToken(officer);

            MvcResult result = mockMvc.perform(get("/schemes/admin/all")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.authenticated").value(true))
                    .andExpect(jsonPath("$.userType").value("OFFICER"))
                    .andExpect(jsonPath("$.userId").value(99))
                    .andExpect(jsonPath("$.subject").value("admin"))
                    .andExpect(jsonPath("$.role").value("ADMIN"))
                    .andExpect(jsonPath("$.authorities[0]").value("ROLE_ADMIN"))
                    .andReturn();

            assertThat(result.getRequest().getSession(false)).isNull();
        }

        @Test
        @DisplayName("returns JSON 403 when authenticated principal lacks @PreAuthorize role")
        void roleProtectedEndpoint_wrongRole_returnsJson403() throws Exception {
            Beneficiary beneficiary = Beneficiary.builder()
                    .id(7)
                    .email("citizen@example.com")
                    .build();
            String token = jwtService.generateBeneficiaryToken(beneficiary);

            mockMvc.perform(get("/probe/admin-only")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.status").value(403))
                    .andExpect(jsonPath("$.error").value("Forbidden"))
                    .andExpect(jsonPath("$.path").value("/probe/admin-only"));
        }
    }

    @Nested
    @WebMvcTest(controllers = SecurityProbeController.class)
    @Import({SecurityConfig.class, JwtService.class, GlobalExceptionHandler.class, ApiErrorResponse.class})
    @ContextConfiguration(classes = {
            GovernmentSchemeApplication.class,
            SecurityProbeController.class,
            SecurityConfig.class,
            JwtService.class,
            GlobalExceptionHandler.class,
            ApiErrorResponse.class
    })
    @ActiveProfiles("test")
    @DisplayName("when app.security.require-authentication=false (Option B default)")
    class OptionBTransitionMode {

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private JwtService jwtService;

        @Test
        @DisplayName("preserves unauthenticated access while still populating valid JWT principals")
        void optionB_preservesAccessAndProcessesJwt() throws Exception {
            mockMvc.perform(get("/schemes/admin/all"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.authenticated").value(false));

            Beneficiary beneficiary = Beneficiary.builder()
                    .id(15)
                    .email("user15@example.com")
                    .build();
            String token = jwtService.generateBeneficiaryToken(beneficiary);

            mockMvc.perform(get("/schemes/admin/all")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.authenticated").value(true))
                    .andExpect(jsonPath("$.userType").value("BENEFICIARY"))
                    .andExpect(jsonPath("$.userId").value(15))
                    .andExpect(jsonPath("$.role").value("BENEFICIARY"));
        }
    }
}
