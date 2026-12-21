import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { API_BASE_URL as API_BASE, authFetch } from '../services/api';
import './Notifications.css';

function Notifications() {
    const navigate = useNavigate();

    const [notifications, setNotifications] = useState([]);
    const [unreadCount, setUnreadCount] = useState(null);
    const [markingIds, setMarkingIds] = useState({});
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState('');

    const beneficiaryId = sessionStorage.getItem('beneficiaryId');
    const isLoggedIn = sessionStorage.getItem('isLoggedIn');

    const fetchUnreadCount = async () => {
        if (!beneficiaryId) {
            return;
        }

        try {
            const response = await authFetch(
                `${API_BASE}/notifications/beneficiary/${beneficiaryId}/unread-count`,
                {},
                'beneficiary'
            );

            if (!response.ok) {
                return;
            }

            const count = await response.json();
            const parsed = Number(count);
            if (Number.isFinite(parsed)) {
                setUnreadCount(Math.max(0, parsed));
            }
        } catch (err) {
            console.error('Error loading unread notification count:', err);
        }
    };

    const fetchNotifications = async () => {
        try {
            setLoading(true);
            setError('');

            const response = await authFetch(
                `${API_BASE}/notifications/beneficiary/${beneficiaryId}`,
                {},
                'beneficiary'
            );

            if (!response.ok) {
                throw new Error('Failed to load notifications.');
            }

            const data = await response.json();
            const list = Array.isArray(data) ? data : [];
            setNotifications(list);
            setUnreadCount(
                Math.max(0, list.filter((item) => !item.read).length)
            );
            fetchUnreadCount();
        } catch (err) {
            console.error('Error loading notifications:', err);
            setError('Unable to load notifications. Please try again.');
        } finally {
            setLoading(false);
        }
    };

    useEffect(() => {
        if (!beneficiaryId || isLoggedIn !== 'true') {
            navigate('/login');
            return;
        }

        fetchNotifications();
    }, [beneficiaryId, isLoggedIn, navigate]);

    const markAsRead = async (notificationId) => {
        if (!notificationId || markingIds[notificationId]) {
            return false;
        }

        setMarkingIds((previous) => ({ ...previous, [notificationId]: true }));
        setError('');

        try {
            const response = await authFetch(
                `${API_BASE}/notifications/${notificationId}/read`,
                {
                    method: 'PUT'
                },
                'beneficiary'
            );

            if (!response.ok) {
                throw new Error('Failed to mark notification as read.');
            }

            setNotifications((previous) =>
                previous.map((notification) =>
                    notification.id === notificationId
                        ? { ...notification, read: true }
                        : notification
                )
            );
            setUnreadCount((previous) =>
                previous === null ? 0 : Math.max(0, previous - 1)
            );
            fetchUnreadCount();
            return true;
        } catch (err) {
            console.error('Error marking notification as read:', err);
            setError('Unable to mark notification as read. Please try again.');
            return false;
        } finally {
            setMarkingIds((previous) => {
                const next = { ...previous };
                delete next[notificationId];
                return next;
            });
        }
    };

    const handleNotificationClick = async (notification) => {
        if (!notification.read) {
            await markAsRead(notification.id);
        }

        if (
            notification.type === 'DOCUMENT_REQUEST' &&
            notification.applicationId
        ) {
            navigate(
                `/track?applicationId=${notification.applicationId}`
            );
            return;
        }

        if (notification.applicationId) {
            navigate(
                `/track?applicationId=${notification.applicationId}`
            );
        }
    };

    const formatDate = (dateString) => {
        if (!dateString) return '';

        return new Date(dateString).toLocaleString('en-IN', {
            day: '2-digit',
            month: 'short',
            year: 'numeric',
            hour: '2-digit',
            minute: '2-digit'
        });
    };

    const getNotificationIcon = (type) => {
        switch (type) {
            case 'DOCUMENT_REQUEST':
                return '📄';

            case 'APPLICATION_UPDATE':
                return '📋';

            case 'DISBURSEMENT_UPDATE':
                return '💰';

            default:
                return '🔔';
        }
    };

    if (loading) {
        return (
            <div className="notifications-page">
                <div className="notifications-container">
                    <h1>Notifications</h1>
                    <p className="notifications-loading">
                        Loading notifications...
                    </p>
                </div>
            </div>
        );
    }

    return (
        <div className="notifications-page">
            <div className="notifications-container">

                <div className="notifications-header">
                    <div>
                        <div className="notifications-heading-row">
                            <h1>Notifications</h1>
                            {unreadCount !== null && (
                                <span
                                    className="notifications-unread-badge"
                                    aria-label={`${unreadCount} unread notifications`}
                                >
                                    {unreadCount} unread
                                </span>
                            )}
                        </div>
                        <p>
                            Stay updated about your applications and
                            document requirements.
                        </p>
                    </div>

                    <button
                        className="notification-refresh-btn"
                        onClick={fetchNotifications}
                    >
                        Refresh
                    </button>
                </div>

                {error && (
                    <div className="notifications-error" role="alert">
                        {error}
                    </div>
                )}

                {!error && notifications.length === 0 && (
                    <div className="notifications-empty">
                        <div className="notifications-empty-icon">
                            🔔
                        </div>

                        <h2>No notifications</h2>

                        <p>
                            You are all caught up. New alerts will
                            appear here.
                        </p>
                    </div>
                )}

                {!error && notifications.length > 0 && (
                    <div className="notifications-list">

                        {notifications.map((notification) => (
                            <div
                                key={notification.id}
                                className={`notification-card ${
                                    notification.read
                                        ? 'notification-read'
                                        : 'notification-unread'
                                }`}
                            >

                                <div className="notification-icon">
                                    {getNotificationIcon(
                                        notification.type
                                    )}
                                </div>

                                <div className="notification-content">

                                    <div className="notification-title-row">
                                        <h2>
                                            {notification.title}
                                        </h2>

                                        {!notification.read && (
                                            <span className="notification-new">
                                                NEW
                                            </span>
                                        )}
                                    </div>

                                    <p className="notification-message">
                                        {notification.message}
                                    </p>

                                    {notification.stageNumber && (
                                        <p className="notification-stage">
                                            Stage {notification.stageNumber}
                                        </p>
                                    )}

                                    <div className="notification-footer">

                                        <span className="notification-date">
                                            {formatDate(
                                                notification.createdAt
                                            )}
                                        </span>

                                        <div className="notification-actions">
                                            {!notification.read && (
                                                <button
                                                    type="button"
                                                    className="notification-mark-read-btn"
                                                    disabled={Boolean(
                                                        markingIds[
                                                            notification.id
                                                        ]
                                                    )}
                                                    onClick={() =>
                                                        markAsRead(
                                                            notification.id
                                                        )
                                                    }
                                                >
                                                    {markingIds[notification.id]
                                                        ? 'Marking...'
                                                        : 'Mark as read'}
                                                </button>
                                            )}

                                            {notification.applicationId && (
                                                <button
                                                    type="button"
                                                    className="notification-action"
                                                    onClick={() =>
                                                        handleNotificationClick(
                                                            notification
                                                        )
                                                    }
                                                >
                                                    {notification.type ===
                                                    'DOCUMENT_REQUEST'
                                                        ? 'View & Upload →'
                                                        : 'View Details →'}
                                                </button>
                                            )}
                                        </div>

                                    </div>
                                </div>
                            </div>
                        ))}

                    </div>
                )}
            </div>
        </div>
    );
}

export default Notifications;