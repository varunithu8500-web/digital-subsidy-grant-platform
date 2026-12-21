package com.dsgp.authentication.security;

import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.entity.OfficerRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("JwtAuthenticationFilter")
class JwtAuthenticationFilterTest {

    private static final String TEST_SECRET = Base64.getEncoder()
            .encodeToString("dsgp-filter-test-signing-key-32b!".getBytes(StandardCharsets.UTF_8));

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("does not create principal when Authorization header is absent")
    void missingHeader_leavesContextEmpty() throws Exception {
        JwtService jwtService = new JwtService(TEST_SECRET, 86_400_000L);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/applications");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    @DisplayName("sets DsgpUserPrincipal and authorities for valid Bearer token")
    void validBearerToken_populatesSecurityContext() throws Exception {
        JwtService jwtService = new JwtService(TEST_SECRET, 86_400_000L);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService);

        Officer officer = Officer.builder()
                .id(42L)
                .username("finance.approver")
                .role(OfficerRole.FINANCE_APPROVER)
                .build();
        String token = jwtService.generateOfficerToken(officer);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/disbursements");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.isAuthenticated()).isTrue();
        assertThat(auth.getPrincipal()).isInstanceOf(DsgpUserPrincipal.class);

        DsgpUserPrincipal principal = (DsgpUserPrincipal) auth.getPrincipal();
        assertThat(principal.getUserId()).isEqualTo(42L);
        assertThat(principal.getUserType()).isEqualTo(DsgpUserPrincipal.USER_TYPE_OFFICER);
        assertThat(principal.getSubject()).isEqualTo("finance.approver");
        assertThat(auth.getAuthorities())
                .extracting(a -> a.getAuthority())
                .containsExactly("ROLE_FINANCE_APPROVER");
    }

    @Test
    @DisplayName("clears SecurityContext and never authenticates when Bearer token is invalid")
    void invalidBearerToken_clearsSecurityContext() throws Exception {
        JwtService jwtService = new JwtService(TEST_SECRET, 86_400_000L);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("stale", null)
        );

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/applications");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer tampered.token.value");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(chain.getRequest()).isNotNull();
    }
}
