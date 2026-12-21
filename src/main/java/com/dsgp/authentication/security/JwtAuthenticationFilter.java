package com.dsgp.authentication.security;

import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

/**
 * Spring Security filter that authenticates incoming requests carrying a valid
 * {@code Authorization: Bearer <token>} header.
 *
 * <p>Intentionally NOT registered as a Spring {@code @Component} so Spring Boot
 * does not auto-register it outside {@code SecurityFilterChain}. Registered once
 * via {@code SecurityConfig} before {@code UsernamePasswordAuthenticationFilter}.
 */
@Slf4j
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final BeneficiaryRepository beneficiaryRepository;

    public JwtAuthenticationFilter(JwtService jwtService) {
        this(jwtService, null);
    }

    public JwtAuthenticationFilter(JwtService jwtService, BeneficiaryRepository beneficiaryRepository) {
        this.jwtService = jwtService;
        this.beneficiaryRepository = beneficiaryRepository;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = header.substring(BEARER_PREFIX.length()).trim();
        if (token.isEmpty()) {
            SecurityContextHolder.clearContext();
            filterChain.doFilter(request, response);
            return;
        }

        try {
            DsgpUserPrincipal principal = jwtService.parseAndValidate(token);

            if (isRevokedBeneficiaryToken(principal)) {
                SecurityContextHolder.clearContext();
                log.warn(
                        "Rejected revoked beneficiary JWT on {} {}",
                        request.getMethod(),
                        request.getRequestURI()
                );
                filterChain.doFilter(request, response);
                return;
            }

            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(
                            principal,
                            null,
                            principal.getAuthorities()
                    );
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));

            SecurityContextHolder.getContext().setAuthentication(authentication);
        } catch (JwtException | IllegalArgumentException ex) {
            SecurityContextHolder.clearContext();
            log.warn(
                    "Rejected invalid Bearer JWT on {} {}: {}",
                    request.getMethod(),
                    request.getRequestURI(),
                    ex.getClass().getSimpleName()
            );
        }

        filterChain.doFilter(request, response);
    }

    private boolean isRevokedBeneficiaryToken(DsgpUserPrincipal principal) {
        if (beneficiaryRepository == null || !principal.isBeneficiary()) {
            return false;
        }

        Optional<Beneficiary> beneficiaryOpt =
                beneficiaryRepository.findById(principal.getUserId().intValue());

        if (beneficiaryOpt.isEmpty()) {
            return true;
        }

        return beneficiaryOpt.get().getTokenVersion() != principal.getTokenVersion();
    }
}
