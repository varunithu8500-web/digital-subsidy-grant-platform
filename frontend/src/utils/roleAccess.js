export const ANALYTICS_ALLOWED_ROLES = Object.freeze([
    'ADMIN',
    'FINANCE_APPROVER',
    'DISTRICT_OFFICER'
]);

/**
 * Matches backend SecurityConfig rule for /disbursements/analytics/**:
 * allowed for ADMIN, FINANCE_APPROVER, and DISTRICT_OFFICER only.
 */
export function canViewDisbursementAnalytics(role) {
    return typeof role === 'string' && ANALYTICS_ALLOWED_ROLES.includes(role);
}
