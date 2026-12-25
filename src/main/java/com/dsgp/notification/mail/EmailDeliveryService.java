package com.dsgp.notification.mail;

/**
 * Provider-agnostic abstraction for dispatching plain-text transactional emails.
 *
 * <p>Implementations include SMTP (default for local development) and the Brevo
 * HTTPS transactional email API (used where outbound SMTP ports are blocked).
 *
 * <p>Implementations must throw a {@link org.springframework.mail.MailException}
 * subclass on delivery failure and must never log API keys, OTP codes,
 * password-reset tokens, or email bodies.
 */
public interface EmailDeliveryService {

    /**
     * Sends a plain-text transactional email.
     *
     * @param from    sender email address
     * @param to      recipient email address
     * @param subject email subject line
     * @param body    plain-text email body
     */
    void send(String from, String to, String subject, String body);
}
