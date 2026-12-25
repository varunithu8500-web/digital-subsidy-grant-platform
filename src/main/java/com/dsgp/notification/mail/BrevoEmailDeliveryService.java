package com.dsgp.notification.mail;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mail.MailSendException;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Map;

/**
 * {@link EmailDeliveryService} implementation using the Brevo HTTPS transactional email API.
 * Active when {@code app.mail.provider=brevo} (e.g., Railway environments where outbound
 * SMTP port 587 is blocked).
 *
 * <p>Security guarantees: never logs API keys, OTPs, password-reset tokens, or email bodies.
 */
@Service
@Slf4j
@ConditionalOnProperty(name = "app.mail.provider", havingValue = "brevo")
public class BrevoEmailDeliveryService implements EmailDeliveryService {

    private static final String API_KEY_HEADER = "api-key";

    private final RestClient restClient;
    private final String apiUrl;
    private final String apiKey;

    @Autowired
    public BrevoEmailDeliveryService(
            @Value("${app.mail.brevo.api-url:https://api.brevo.com/v3/smtp/email}") String apiUrl,
            @Value("${app.mail.brevo.api-key:}") String apiKey,
            @Value("${app.mail.brevo.connect-timeout-ms:5000}") int connectTimeoutMs,
            @Value("${app.mail.brevo.read-timeout-ms:10000}") int readTimeoutMs) {
        this(buildRestClient(connectTimeoutMs, readTimeoutMs), apiUrl, apiKey);
    }

    /** Package-private/test constructor allowing injection of a custom {@link RestClient}. */
    BrevoEmailDeliveryService(RestClient restClient, String apiUrl, String apiKey) {
        this.restClient = restClient;
        this.apiUrl = apiUrl;
        this.apiKey = apiKey;
    }

    private static RestClient buildRestClient(int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeoutMs);
        requestFactory.setReadTimeout(readTimeoutMs);
        return RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public void send(String from, String to, String subject, String body) {
        if (apiKey == null || apiKey.isBlank()) {
            log.error("[BrevoMail] Brevo API key is missing or blank; refusing to dispatch email to {}",
                    maskEmail(to));
            throw new MailSendException("Brevo API key is not configured.");
        }

        Map<String, Object> payload = Map.of(
                "sender", Map.of("email", from),
                "to", List.of(Map.of("email", to)),
                "subject", subject,
                "textContent", body
        );

        try {
            restClient.post()
                    .uri(apiUrl)
                    .header(API_KEY_HEADER, apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();

            log.debug("[BrevoMail] Email dispatched successfully to {}", maskEmail(to));
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            log.warn("[BrevoMail] Brevo API rejected email to {} with HTTP {}", maskEmail(to), status);
            throw new MailSendException("Brevo API returned HTTP " + status);
        } catch (ResourceAccessException ex) {
            log.warn("[BrevoMail] Network or timeout error sending email to {}: {}",
                    maskEmail(to), ex.getClass().getSimpleName());
            throw new MailSendException("Network failure while contacting Brevo API", ex);
        } catch (RestClientException ex) {
            log.warn("[BrevoMail] Unexpected client error sending email to {}: {}",
                    maskEmail(to), ex.getClass().getSimpleName());
            throw new MailSendException("Unexpected error while contacting Brevo API", ex);
        }
    }

    private String maskEmail(String email) {
        if (email == null || !email.contains("@")) {
            return "***";
        }
        String[] parts = email.split("@", 2);
        String local = parts[0];
        String prefix = local.length() <= 2 ? local.charAt(0) + "***" : local.substring(0, 2) + "***";
        return prefix + "@" + parts[1];
    }
}
