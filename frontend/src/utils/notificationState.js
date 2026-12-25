/**
 * Pure UI state helpers for notification badge display and the
 * Finance Approver Pending Stage Documents panel.
 */

export function formatUnreadNotificationBadge(rawCount) {
    const parsed = Number(rawCount);
    if (!Number.isFinite(parsed) || parsed <= 0) {
        return { count: 0, label: 'Notifications', ariaLabel: 'Notifications' };
    }
    const count = Math.floor(parsed);
    const display = count > 99 ? '99+' : String(count);
    return {
        count,
        label: `Notifications (${display})`,
        ariaLabel: `Notifications (${count} unread)`
    };
}

export function getPendingStageDocsViewState({ loading, error, items }) {
    if (loading) {
        return { mode: 'loading', count: 0 };
    }
    if (error) {
        return { mode: 'error', count: 0, message: error };
    }
    const list = Array.isArray(items) ? items : [];
    if (list.length === 0) {
        return { mode: 'empty', count: 0 };
    }
    return { mode: 'ready', count: list.length };
}
