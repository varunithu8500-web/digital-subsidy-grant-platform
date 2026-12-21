import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import {
    clearBeneficiarySession,
    requestPasswordReset,
    resetPassword
} from '../services/api';
import './ForgotPassword.css';

const GENERIC_REQUEST_MESSAGE =
    'If an account exists for that email, a password reset code has been sent.';
const RESEND_COOLDOWN_SECONDS = 60;
const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const OTP_PATTERN = /^\d{6}$/;

function ForgotPassword() {
    const [step, setStep] = useState('request'); // 'request' | 'reset' | 'success'
    const [email, setEmail] = useState('');
    const [submittedEmail, setSubmittedEmail] = useState('');

    const [otp, setOtp] = useState('');
    const [newPassword, setNewPassword] = useState('');
    const [confirmPassword, setConfirmPassword] = useState('');
    const [showNewPassword, setShowNewPassword] = useState(false);
    const [showConfirmPassword, setShowConfirmPassword] = useState(false);

    const [loading, setLoading] = useState(false);
    const [resendLoading, setResendLoading] = useState(false);
    const [error, setError] = useState('');
    const [infoMessage, setInfoMessage] = useState('');
    const [successMessage, setSuccessMessage] = useState('');

    const [resendCooldown, setResendCooldown] = useState(0);
    const cooldownRef = useRef(null);
    const requestIdRef = useRef(0);

    useEffect(() => {
        return () => {
            requestIdRef.current += 1;
        };
    }, []);

    useEffect(() => {
        if (resendCooldown > 0) {
            cooldownRef.current = setTimeout(
                () => setResendCooldown((prev) => prev - 1),
                1000
            );
        }
        return () => clearTimeout(cooldownRef.current);
    }, [resendCooldown]);

    const clearSensitiveFields = () => {
        setOtp('');
        setNewPassword('');
        setConfirmPassword('');
        setShowNewPassword(false);
        setShowConfirmPassword(false);
    };

    const handleRequestSubmit = async (e) => {
        e.preventDefault();
        if (loading || resendLoading) {
            return;
        }
        setError('');
        setInfoMessage('');

        const trimmedEmail = email.trim();
        if (!EMAIL_PATTERN.test(trimmedEmail)) {
            setError('Please enter a valid email address.');
            return;
        }

        const currentRequestId = ++requestIdRef.current;
        setLoading(true);
        try {
            const { ok, data } = await requestPasswordReset(trimmedEmail);
            if (requestIdRef.current !== currentRequestId) {
                return;
            }

            if (!ok) {
                setError(
                    data.message ||
                        'Please enter a valid email address and try again.'
                );
                return;
            }

            setSubmittedEmail(trimmedEmail);
            setInfoMessage(data.message || GENERIC_REQUEST_MESSAGE);
            clearSensitiveFields();
            setResendCooldown(RESEND_COOLDOWN_SECONDS);
            setStep('reset');
        } catch {
            if (requestIdRef.current !== currentRequestId) {
                return;
            }
            setError(
                'Unable to reach the server. Please check your connection and try again.'
            );
        } finally {
            if (requestIdRef.current === currentRequestId) {
                setLoading(false);
            }
        }
    };

    const handleResendCode = async () => {
        if (
            resendCooldown > 0 ||
            resendLoading ||
            loading ||
            !submittedEmail
        ) {
            return;
        }

        const currentRequestId = ++requestIdRef.current;
        setError('');
        setResendLoading(true);

        try {
            const { ok, data } = await requestPasswordReset(submittedEmail);
            if (requestIdRef.current !== currentRequestId) {
                return;
            }

            if (!ok) {
                setError(
                    data.message ||
                        'Unable to process your request right now. Please try again.'
                );
                return;
            }

            setInfoMessage(data.message || GENERIC_REQUEST_MESSAGE);
            setResendCooldown(RESEND_COOLDOWN_SECONDS);
        } catch {
            if (requestIdRef.current !== currentRequestId) {
                return;
            }
            setError(
                'Unable to reach the server. Please check your connection and try again.'
            );
        } finally {
            if (requestIdRef.current === currentRequestId) {
                setResendLoading(false);
            }
        }
    };

    const handleResetSubmit = async (e) => {
        e.preventDefault();
        if (loading || resendLoading) {
            return;
        }
        setError('');

        if (!OTP_PATTERN.test(otp)) {
            setError('Please enter the 6-digit verification code.');
            return;
        }

        if (newPassword.length < 8 || newPassword.length > 72) {
            setError('Password must be between 8 and 72 characters.');
            return;
        }

        if (newPassword !== confirmPassword) {
            setError('New password and confirmation do not match.');
            return;
        }

        const currentRequestId = ++requestIdRef.current;
        setLoading(true);
        try {
            const { ok, data } = await resetPassword(
                submittedEmail,
                otp,
                newPassword
            );
            if (requestIdRef.current !== currentRequestId) {
                return;
            }

            if (!ok || !data.success) {
                setError(
                    data.message ||
                        'Invalid or expired password reset code. Please try again.'
                );
                return;
            }

            // Invalidate any existing beneficiary session so stale JWTs are cleared.
            clearBeneficiarySession();
            if (typeof window !== 'undefined') {
                window.dispatchEvent(
                    new CustomEvent('dsgp:auth-expired', {
                        detail: { sessionType: 'beneficiary' }
                    })
                );
            }

            clearSensitiveFields();
            setResendCooldown(0);
            setSuccessMessage(
                data.message ||
                    'Password has been reset successfully. Please log in.'
            );
            setStep('success');
        } catch {
            if (requestIdRef.current !== currentRequestId) {
                return;
            }
            setError(
                'Unable to reach the server. Please check your connection and try again.'
            );
        } finally {
            if (requestIdRef.current === currentRequestId) {
                setLoading(false);
            }
        }
    };

    const handleUseDifferentEmail = () => {
        if (loading || resendLoading) {
            return;
        }
        requestIdRef.current += 1;
        clearSensitiveFields();
        setSubmittedEmail('');
        setError('');
        setInfoMessage('');
        setResendCooldown(0);
        setStep('request');
    };

    return (
        <div className="forgot-password-page">
            <main className="forgot-password-main">
                <div className="forgot-password-card">

                    {step === 'request' && (
                        <>
                            <div className="forgot-password-card-header">
                                <h2>Forgot Password?</h2>
                                <p>
                                    Enter your registered email address to
                                    receive a 6-digit password reset code.
                                </p>
                            </div>

                            {error && (
                                <div
                                    className="forgot-password-alert forgot-password-alert-error"
                                    role="alert"
                                >
                                    {error}
                                </div>
                            )}

                            <form
                                className="forgot-password-form"
                                onSubmit={handleRequestSubmit}
                                noValidate
                            >
                                <div className="forgot-password-form-group">
                                    <label htmlFor="reset-email">
                                        Email Address
                                    </label>
                                    <input
                                        type="email"
                                        id="reset-email"
                                        value={email}
                                        onChange={(e) => setEmail(e.target.value)}
                                        placeholder="Enter your email address"
                                        autoComplete="email"
                                        required
                                    />
                                </div>

                                <button
                                    type="submit"
                                    className="forgot-password-button"
                                    disabled={loading}
                                >
                                    {loading ? 'Sending...' : 'Send Reset Code'}
                                </button>
                            </form>

                            <div className="forgot-password-back">
                                <Link to="/login">← Back to Login</Link>
                            </div>

                            <div className="forgot-password-security-notice">
                                <strong>Security Notice</strong>
                                <p>
                                    Reset codes expire in 10 minutes and are
                                    single-use. Never share your verification
                                    code with anyone.
                                </p>
                            </div>
                        </>
                    )}

                    {step === 'reset' && (
                        <>
                            <div className="forgot-password-card-header">
                                <h2>Reset Your Password</h2>
                                <p>
                                    Check your inbox for{' '}
                                    <strong>{submittedEmail}</strong> and enter
                                    your reset code below.
                                </p>
                            </div>

                            {infoMessage && (
                                <div
                                    className="forgot-password-alert forgot-password-alert-info"
                                    role="status"
                                >
                                    {infoMessage}
                                </div>
                            )}

                            {error && (
                                <div
                                    className="forgot-password-alert forgot-password-alert-error"
                                    role="alert"
                                >
                                    {error}
                                </div>
                            )}

                            <form
                                className="forgot-password-form"
                                onSubmit={handleResetSubmit}
                                noValidate
                            >
                                <div className="forgot-password-form-group">
                                    <label htmlFor="reset-otp">
                                        6-Digit Reset Code
                                    </label>
                                    <input
                                        type="text"
                                        id="reset-otp"
                                        className="forgot-password-otp-input"
                                        inputMode="numeric"
                                        autoComplete="one-time-code"
                                        maxLength={6}
                                        value={otp}
                                        onChange={(e) =>
                                            setOtp(
                                                e.target.value.replace(/\D/g, '')
                                            )
                                        }
                                        placeholder="000000"
                                        required
                                    />
                                </div>

                                <div className="forgot-password-form-group">
                                    <label htmlFor="new-password">
                                        New Password
                                    </label>
                                    <div className="forgot-password-input-wrapper">
                                        <input
                                            type={
                                                showNewPassword
                                                    ? 'text'
                                                    : 'password'
                                            }
                                            id="new-password"
                                            value={newPassword}
                                            onChange={(e) =>
                                                setNewPassword(e.target.value)
                                            }
                                            placeholder="8 to 72 characters"
                                            autoComplete="new-password"
                                            minLength={8}
                                            maxLength={72}
                                            required
                                        />
                                        <button
                                            type="button"
                                            className="forgot-password-toggle"
                                            onClick={() =>
                                                setShowNewPassword(
                                                    (prev) => !prev
                                                )
                                            }
                                            aria-label={
                                                showNewPassword
                                                    ? 'Hide new password'
                                                    : 'Show new password'
                                            }
                                        >
                                            {showNewPassword ? 'Hide' : 'Show'}
                                        </button>
                                    </div>
                                    <span className="forgot-password-hint">
                                        Use 8 to 72 characters.
                                    </span>
                                </div>

                                <div className="forgot-password-form-group">
                                    <label htmlFor="confirm-password">
                                        Confirm New Password
                                    </label>
                                    <div className="forgot-password-input-wrapper">
                                        <input
                                            type={
                                                showConfirmPassword
                                                    ? 'text'
                                                    : 'password'
                                            }
                                            id="confirm-password"
                                            value={confirmPassword}
                                            onChange={(e) =>
                                                setConfirmPassword(
                                                    e.target.value
                                                )
                                            }
                                            placeholder="Re-enter your new password"
                                            autoComplete="new-password"
                                            minLength={8}
                                            maxLength={72}
                                            required
                                        />
                                        <button
                                            type="button"
                                            className="forgot-password-toggle"
                                            onClick={() =>
                                                setShowConfirmPassword(
                                                    (prev) => !prev
                                                )
                                            }
                                            aria-label={
                                                showConfirmPassword
                                                    ? 'Hide confirm password'
                                                    : 'Show confirm password'
                                            }
                                        >
                                            {showConfirmPassword
                                                ? 'Hide'
                                                : 'Show'}
                                        </button>
                                    </div>
                                </div>

                                <button
                                    type="submit"
                                    className="forgot-password-button"
                                    disabled={loading || resendLoading}
                                >
                                    {loading
                                        ? 'Resetting Password...'
                                        : 'Reset Password'}
                                </button>
                            </form>

                            <div className="forgot-password-resend">
                                <span>Didn&apos;t receive a code?</span>{' '}
                                <button
                                    type="button"
                                    className="forgot-password-link-button"
                                    onClick={handleResendCode}
                                    disabled={
                                        resendCooldown > 0 ||
                                        resendLoading ||
                                        loading
                                    }
                                >
                                    {resendLoading
                                        ? 'Sending...'
                                        : resendCooldown > 0
                                            ? `Resend in ${resendCooldown}s`
                                            : 'Resend Code'}
                                </button>
                            </div>

                            <div className="forgot-password-secondary-actions">
                                <button
                                    type="button"
                                    className="forgot-password-text-button"
                                    onClick={handleUseDifferentEmail}
                                    disabled={loading || resendLoading}
                                >
                                    Use a different email
                                </button>
                                <Link to="/login">← Back to Login</Link>
                            </div>
                        </>
                    )}

                    {step === 'success' && (
                        <div className="forgot-password-success">
                            <div
                                className="forgot-password-success-icon"
                                aria-hidden="true"
                            >
                                ✓
                            </div>

                            <h2>Password Reset Successful</h2>

                            <p>{successMessage}</p>

                            <p className="forgot-password-note">
                                For your security, all previous sessions have
                                been signed out. Please log in with your new
                                password.
                            </p>

                            <Link
                                to="/login"
                                className="forgot-password-login-button"
                            >
                                Go to Login
                            </Link>
                        </div>
                    )}

                </div>
            </main>

            <footer className="forgot-password-footer">
                <p>
                    &copy; 2024 Digital Subsidy &amp; Grant Platform (DSGP)
                </p>
            </footer>
        </div>
    );
}

export default ForgotPassword;
