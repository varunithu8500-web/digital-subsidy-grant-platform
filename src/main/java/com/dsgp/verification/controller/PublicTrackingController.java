package com.dsgp.verification.controller;

import com.dsgp.application.util.TrackingReferenceGenerator;
import com.dsgp.config.ApiErrorResponse;
import com.dsgp.verification.dto.PublicTrackingResponse;
import com.dsgp.verification.service.VerificationService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Public, unauthenticated read-only application tracking endpoint.
 *
 * <p>Base path: {@code /public/tracking}
 * (full path: {@code /api/v1/public/tracking/{reference}}).
 *
 * <p>Returns a uniform HTTP 404 for both malformed and unknown references so
 * callers cannot enumerate application IDs or probe reference formats.
 */
@RestController
@RequestMapping("/public/tracking")
@RequiredArgsConstructor
public class PublicTrackingController {

    private static final String NOT_FOUND_MESSAGE = "No application found for the provided tracking reference.";

    private final VerificationService verificationService;

    @GetMapping("/{reference}")
    public ResponseEntity<?> trackByReference(
            @PathVariable String reference,
            HttpServletRequest request) {

        String normalized = TrackingReferenceGenerator.normalize(reference);
        if (!TrackingReferenceGenerator.isValid(normalized)) {
            return notFound(request);
        }

        Optional<PublicTrackingResponse> result = verificationService.getPublicTrackingStatus(normalized);
        if (result.isEmpty()) {
            return notFound(request);
        }

        return ResponseEntity.ok(result.get());
    }

    private ResponseEntity<ApiErrorResponse> notFound(HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                ApiErrorResponse.builder()
                        .status(HttpStatus.NOT_FOUND.value())
                        .error(HttpStatus.NOT_FOUND.getReasonPhrase())
                        .message(NOT_FOUND_MESSAGE)
                        .path(request.getRequestURI())
                        .timestamp(LocalDateTime.now())
                        .build()
        );
    }
}
