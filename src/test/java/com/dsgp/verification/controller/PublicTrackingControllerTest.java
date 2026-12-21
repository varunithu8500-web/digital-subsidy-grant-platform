package com.dsgp.verification.controller;

import com.dsgp.GovernmentSchemeApplication;
import com.dsgp.application.util.TrackingReferenceGenerator;
import com.dsgp.authentication.security.AuditIdentityService;
import com.dsgp.authentication.security.JwtService;
import com.dsgp.authentication.security.OwnershipAuthorizationService;
import com.dsgp.beneficiary.security.SecurityConfig;
import com.dsgp.config.ApiErrorResponse;
import com.dsgp.config.GlobalExceptionHandler;
import com.dsgp.verification.dto.PublicTrackingResponse;
import com.dsgp.verification.service.VerificationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies {@link PublicTrackingController} security and response contract
 * with {@code app.security.require-authentication=true}.
 */
@WebMvcTest(controllers = {PublicTrackingController.class, VerificationController.class})
@ContextConfiguration(classes = {
        GovernmentSchemeApplication.class,
        SecurityConfig.class,
        JwtService.class,
        GlobalExceptionHandler.class,
        ApiErrorResponse.class,
        AuditIdentityService.class,
        PublicTrackingController.class,
        VerificationController.class
})
@ActiveProfiles("test")
@TestPropertySource(properties = "app.security.require-authentication=true")
@DisplayName("Stage 1D-4D-2 Public Tracking Controller (enforcement enabled)")
class PublicTrackingControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private VerificationService verificationService;

    @MockBean
    private OwnershipAuthorizationService ownershipAuthorizationService;

    @Test
    @DisplayName("Valid reference returns 200 with only non-PII public fields without authentication")
    void validReference_returnsSafeFieldsUnauthenticated() throws Exception {
        String ref = TrackingReferenceGenerator.generate();
        LocalDateTime submitted = LocalDateTime.of(2026, 4, 1, 10, 0);
        LocalDateTime updated = LocalDateTime.of(2026, 4, 3, 14, 30);

        PublicTrackingResponse response = PublicTrackingResponse.builder()
                .trackingReference(ref)
                .schemeName("PM-KISAN Samman Nidhi")
                .applicationStatus("UNDER_REVIEW")
                .currentStage("FIELD_REVIEW")
                .statusMessage("Your application is currently under field verification.")
                .correctionRequired(false)
                .submittedAt(submitted)
                .lastUpdatedAt(updated)
                .build();

        given(verificationService.getPublicTrackingStatus(ref)).willReturn(Optional.of(response));

        mockMvc.perform(get("/public/tracking/{reference}", ref))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trackingReference").value(ref))
                .andExpect(jsonPath("$.schemeName").value("PM-KISAN Samman Nidhi"))
                .andExpect(jsonPath("$.applicationStatus").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.currentStage").value("FIELD_REVIEW"))
                .andExpect(jsonPath("$.statusMessage").value("Your application is currently under field verification."))
                .andExpect(jsonPath("$.correctionRequired").value(false))
                .andExpect(jsonPath("$.submittedAt").exists())
                .andExpect(jsonPath("$.lastUpdatedAt").exists())
                // Explicitly confirm no PII, financial, audit, or document fields exist
                .andExpect(jsonPath("$.applicationId").doesNotExist())
                .andExpect(jsonPath("$.beneficiaryId").doesNotExist())
                .andExpect(jsonPath("$.beneficiaryName").doesNotExist())
                .andExpect(jsonPath("$.aadhaarNumber").doesNotExist())
                .andExpect(jsonPath("$.mobileNumber").doesNotExist())
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.address").doesNotExist())
                .andExpect(jsonPath("$.requestedAmount").doesNotExist())
                .andExpect(jsonPath("$.sanctionedAmount").doesNotExist())
                .andExpect(jsonPath("$.eligibilityScore").doesNotExist())
                .andExpect(jsonPath("$.performedBy").doesNotExist())
                .andExpect(jsonPath("$.remarks").doesNotExist())
                .andExpect(jsonPath("$.history").doesNotExist())
                .andExpect(jsonPath("$.documents").doesNotExist());
    }

    @Test
    @DisplayName("Unknown valid-format reference returns uniform 404")
    void unknownReference_returns404() throws Exception {
        String ref = TrackingReferenceGenerator.generate();
        given(verificationService.getPublicTrackingStatus(ref)).willReturn(Optional.empty());

        mockMvc.perform(get("/public/tracking/{reference}", ref))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("No application found for the provided tracking reference."));
    }

    @Test
    @DisplayName("Malformed references (numeric ID, short, ambiguous chars) return uniform 404 without service call")
    void malformedReferences_returnUniform404() throws Exception {
        String[] malformed = {
                "42",
                "DSGP-1234",
                "DSGP-0000-1111-IIII-LLLL-OOOO-AAAA-BBBB",
                "not-a-reference"
        };

        for (String bad : malformed) {
            mockMvc.perform(get("/public/tracking/{reference}", bad))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.message").value("No application found for the provided tracking reference."));
        }

        verifyNoInteractions(verificationService);
    }

    @Test
    @DisplayName("Lowercase valid reference is normalized before lookup")
    void lowercaseReference_isNormalized() throws Exception {
        String ref = TrackingReferenceGenerator.generate();
        PublicTrackingResponse response = PublicTrackingResponse.builder()
                .trackingReference(ref)
                .schemeName("NSP Scholarship")
                .applicationStatus("CORRECTION_REQUIRED")
                .currentStage("CORRECTION_REQUIRED")
                .statusMessage("Additional corrections are required. Please sign in to view details and resubmit your application.")
                .correctionRequired(true)
                .submittedAt(LocalDateTime.of(2026, 4, 1, 9, 0))
                .lastUpdatedAt(LocalDateTime.of(2026, 4, 2, 11, 0))
                .build();

        given(verificationService.getPublicTrackingStatus(ref)).willReturn(Optional.of(response));

        mockMvc.perform(get("/public/tracking/{reference}", ref.toLowerCase()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trackingReference").value(ref))
                .andExpect(jsonPath("$.correctionRequired").value(true));
    }

    @Test
    @DisplayName("Detailed GET /verification/applications/{id} remains protected (401 unauthenticated)")
    void detailedTrackingEndpoint_remainsProtected() throws Exception {
        mockMvc.perform(get("/verification/applications/1"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(verificationService);
    }

    @Test
    @DisplayName("Document subpath under /public/tracking is not publicly permitted")
    void publicTrackingDocumentsSubpath_isNotPermitted() throws Exception {
        String ref = TrackingReferenceGenerator.generate();

        mockMvc.perform(get("/public/tracking/{reference}/documents", ref))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(verificationService);
    }
}
