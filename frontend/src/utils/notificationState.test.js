import test from 'node:test';
import assert from 'node:assert/strict';
import {
    formatUnreadNotificationBadge,
    getPendingStageDocsViewState
} from './notificationState.js';

test('formats unread notification badge for zero, negative, and invalid counts', () => {
    assert.deepEqual(formatUnreadNotificationBadge(0), {
        count: 0,
        label: 'Notifications',
        ariaLabel: 'Notifications'
    });
    assert.deepEqual(formatUnreadNotificationBadge(-3), {
        count: 0,
        label: 'Notifications',
        ariaLabel: 'Notifications'
    });
    assert.deepEqual(formatUnreadNotificationBadge('invalid'), {
        count: 0,
        label: 'Notifications',
        ariaLabel: 'Notifications'
    });
});

test('formats unread notification badge for positive counts and caps display at 99+', () => {
    assert.deepEqual(formatUnreadNotificationBadge(4), {
        count: 4,
        label: 'Notifications (4)',
        ariaLabel: 'Notifications (4 unread)'
    });
    assert.deepEqual(formatUnreadNotificationBadge(120), {
        count: 120,
        label: 'Notifications (99+)',
        ariaLabel: 'Notifications (120 unread)'
    });
});

test('returns loading, error, empty, and ready states for Pending Stage Documents panel', () => {
    assert.deepEqual(getPendingStageDocsViewState({ loading: true, error: '', items: [] }), {
        mode: 'loading',
        count: 0
    });
    assert.deepEqual(getPendingStageDocsViewState({ loading: false, error: 'HTTP 500', items: [] }), {
        mode: 'error',
        count: 0,
        message: 'HTTP 500'
    });
    assert.deepEqual(getPendingStageDocsViewState({ loading: false, error: '', items: [] }), {
        mode: 'empty',
        count: 0
    });
    assert.deepEqual(
        getPendingStageDocsViewState({ loading: false, error: '', items: [{ documentId: 1 }, { documentId: 2 }] }),
        { mode: 'ready', count: 2 }
    );
});
