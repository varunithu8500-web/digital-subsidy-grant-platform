package com.dsgp.authentication.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

/**
 * Resolves trusted audit actor identity from the authenticated {@link DsgpUserPrincipal}.
 *
 * <p>When {@code app.security.require-authentication=true}, client-supplied
 * {@code officerId}, {@code performedBy}, {@code verifiedBy}, and {@code uploadedBy}
 * values are ignored and derived strictly from the server-verified principal.
 * Beneficiary principals can never impersonate officers.
 *
 * <p>When {@code app.security.require-authentication=false} (transition mode),
 * falls back to the supplied parameter to preserve existing compatibility.
 */
@Service
public class AuditIdentityService {

    private final boolean requireAuthentication;

    public AuditIdentityService(
            @Value("${app.security.require-authentication:false}") boolean requireAuthentication) {
        this.requireAuthentication = requireAuthentication;
    }

    /**
     * Resolves an officer ID for officer-initiated audit logs.
     * Returns {@code null} when invoked by a beneficiary principal so beneficiaries
     * cannot attribute actions to an officer ID.
     */
    public Long resolveOfficerId(Long clientSuppliedOfficerId) {
        if (!requireAuthentication) {
            return clientSuppliedOfficerId;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        return principal.isOfficer() ? principal.getUserId() : null;
    }

    /**
     * Resolves an actor label ({@code performedBy}, {@code verifiedBy}, {@code uploadedBy})
     * from the authenticated principal's subject (officer username or beneficiary email).
     */
    public String resolveActorIdentifier(String clientSuppliedValue) {
        if (!requireAuthentication) {
            return clientSuppliedValue;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        return principal.getSubject();
    }

    /**
     * Resolves an officer-only actor label (rejects beneficiary principals).
     */
    public String resolveOfficerActorIdentifier(String clientSuppliedValue) {
        if (!requireAuthentication) {
            return clientSuppliedValue;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        if (!principal.isOfficer()) {
            throw new AccessDeniedException("An authenticated officer principal is required for this action.");
        }
        return principal.getSubject();
    }

    private DsgpUserPrincipal requireAuthenticatedPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof DsgpUserPrincipal principal) {
            return principal;
        }
        throw new AccessDeniedException("Authenticated DSGP principal is required.");
    }
}
