package com.dsgp.notification.mail;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

@DisplayName("BrevoEmailDeliveryService Tests")
class BrevoEmailDeliveryServiceTest {

    private static final String API_URL = "https://api.brevo.com/v3/smtp/email";
    private static final String API_KEY = "test-brevo-api-key-not-real";

    private MockRestServiceServer server;
    private BrevoEmailDeliveryService service;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        service = new BrevoEmailDeliveryService(builder.build(), API_URL, API_KEY);
    }

    @Test
    @DisplayName("sends POST with expected headers and JSON payload on success")
    void sendsExpectedHeadersAndPayload() {
        server.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("api-key", API_KEY))
                .andExpect(header("Accept", MediaType.APPLICATION_JSON_VALUE))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.sender.email").value("sender@example.com"))
                .andExpect(jsonPath("$.to[0].email").value("user@example.com"))
                .andExpect(jsonPath("$.subject").value("DSGP - Your Email Verification Code"))
                .andExpect(jsonPath("$.textContent").value("Your code is 123456"))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"messageId\":\"<test-id@brevo>\"}"));

        service.send(
                "sender@example.com",
                "user@example.com",
                "DSGP - Your Email Verification Code",
                "Your code is 123456"
        );

        server.verify();
    }

    @Test
    @DisplayName("throws MailSendException without exposing API key when Brevo returns HTTP error")
    void handlesApiFailure() {
        server.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"message\":\"Key not found\"}"));

        assertThatThrownBy(() -> service.send(
                "sender@example.com",
                "user@example.com",
                "Subject",
                "Body"
        ))
                .isInstanceOf(MailSendException.class)
                .hasMessageContaining("401")
                .hasMessageNotContaining(API_KEY);

        server.verify();
    }

    @Test
    @DisplayName("throws MailSendException when Brevo returns HTTP 500")
    void handlesServerFailure() {
        server.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> service.send(
                "sender@example.com",
                "user@example.com",
                "Subject",
                "Body"
        ))
                .isInstanceOf(MailSendException.class)
                .hasMessageContaining("500");

        server.verify();
    }

    @Test
    @DisplayName("throws MailSendException on network timeout / I/O failure")
    void handlesNetworkFailure() {
        server.expect(requestTo(API_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withException(new SocketTimeoutException("connect timed out")));

        assertThatThrownBy(() -> service.send(
                "sender@example.com",
                "user@example.com",
                "Subject",
                "Body"
        ))
                .isInstanceOf(MailSendException.class)
                .hasMessageContaining("Network failure")
                .hasCauseInstanceOf(ResourceAccessException.class);

        server.verify();
    }

    @Test
    @DisplayName("fails fast with MailSendException when API key is blank")
    void failsWhenApiKeyBlank() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer blankServer = MockRestServiceServer.bindTo(builder).build();
        BrevoEmailDeliveryService unconfigured = new BrevoEmailDeliveryService(builder.build(), API_URL, "   ");

        assertThatThrownBy(() -> unconfigured.send(
                "sender@example.com",
                "user@example.com",
                "Subject",
                "Body"
        ))
                .isInstanceOf(MailSendException.class)
                .hasMessageContaining("not configured");

        blankServer.verify();
    }
}
