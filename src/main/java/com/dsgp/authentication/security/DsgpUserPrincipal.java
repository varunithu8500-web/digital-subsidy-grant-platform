package com.dsgp.authentication.security;

import org.springframework.security.core.AuthenticatedPrincipal;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Authenticated principal extracted from a verified DSGP JWT.
 *
 * <p>Stores both {@code userType} ({@code BENEFICIARY} or {@code OFFICER}) and
 * {@code userId} because beneficiary and officer records reside in separate tables
 * whose numeric primary keys can overlap.
 */
public class DsgpUserPrincipal implements AuthenticatedPrincipal {

    public static final String USER_TYPE_BENEFICIARY = "BENEFICIARY";
    public static final String USER_TYPE_OFFICER = "OFFICER";

    private final Long userId;
    private final String userType;
    private final String subject;
    private final String role;
    private final int tokenVersion;
    private final List<GrantedAuthority> authorities;

    public DsgpUserPrincipal(Long userId, String userType, String subject, String role) {
        this(userId, userType, subject, role, 0);
    }

    public DsgpUserPrincipal(Long userId, String userType, String subject, String role, int tokenVersion) {
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.userType = Objects.requireNonNull(userType, "userType must not be null");
        this.subject = Objects.requireNonNull(subject, "subject must not be null");
        this.role = Objects.requireNonNull(role, "role must not be null");
        this.tokenVersion = tokenVersion;
        this.authorities = List.of(new SimpleGrantedAuthority("ROLE_" + role));
    }

    public Long getUserId() {
        return userId;
    }

    public String getUserType() {
        return userType;
    }

    public String getSubject() {
        return subject;
    }

    public String getRole() {
        return role;
    }

    public int getTokenVersion() {
        return tokenVersion;
    }

    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    public boolean isBeneficiary() {
        return USER_TYPE_BENEFICIARY.equals(userType);
    }

    public boolean isOfficer() {
        return USER_TYPE_OFFICER.equals(userType);
    }

    @Override
    public String getName() {
        return subject;
    }
}
