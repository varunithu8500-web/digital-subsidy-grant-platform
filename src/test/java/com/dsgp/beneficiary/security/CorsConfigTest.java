package com.dsgp.beneficiary.security;

import com.dsgp.authentication.security.JwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class CorsConfigTest {

    private SecurityConfig createConfig(String rawOrigins) {
        SecurityConfig config = new SecurityConfig(mock(JwtService.class), new ObjectMapper(), true);
        if (rawOrigins != null) {
            ReflectionTestUtils.setField(config, "allowedOrigins", rawOrigins);
        }
        return config;
    }

    @Test
    void parseAllowedOrigins_trimsWhitespaceAndIgnoresEmptyEntries() {
        List<String> parsed = SecurityConfig.parseAllowedOrigins(
                "  http://localhost:5173 , , http://localhost:5174 ,   "
        );
        assertEquals(List.of("http://localhost:5173", "http://localhost:5174"), parsed);
    }

    @Test
    void defaultOrigins_allowBothLocalhostPortsWithCredentials() {
        CorsConfigurationSource source = createConfig(null).corsConfigurationSource();
        CorsConfiguration cors = source.getCorsConfiguration(new MockHttpServletRequest("OPTIONS", "/auth/login"));

        assertNotNull(cors);
        assertEquals(Boolean.TRUE, cors.getAllowCredentials());
        assertEquals("http://localhost:5173", cors.checkOrigin("http://localhost:5173"));
        assertEquals("http://localhost:5174", cors.checkOrigin("http://localhost:5174"));
        assertNull(cors.checkOrigin("https://evil.example.com"));
        assertEquals(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"), cors.getAllowedMethods());
        assertEquals(List.of("*"), cors.getAllowedHeaders());
    }

    @Test
    void customConfiguredOrigin_isAllowedAndUnconfiguredRejected() {
        CorsConfigurationSource source = createConfig(" https://dsgp.example.org , ").corsConfigurationSource();
        CorsConfiguration cors = source.getCorsConfiguration(new MockHttpServletRequest("GET", "/locations/states"));

        assertNotNull(cors);
        assertEquals(Boolean.TRUE, cors.getAllowCredentials());
        assertEquals("https://dsgp.example.org", cors.checkOrigin("https://dsgp.example.org"));
        assertNull(cors.checkOrigin("http://localhost:5173"));
        assertNull(cors.checkOrigin("https://untrusted.example.org"));
    }
}
