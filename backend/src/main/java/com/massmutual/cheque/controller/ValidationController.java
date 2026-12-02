package com.massmutual.cheque.controller;

import com.massmutual.cheque.dto.ConfirmationDtos.ConfirmationRequest;
import com.massmutual.cheque.dto.ConfirmationDtos.ConfirmationsResponse;
import com.massmutual.cheque.dto.ConfirmationDtos.FieldState;
import com.massmutual.cheque.dto.ConfirmationDtos.HistoryEntry;
import com.massmutual.cheque.dto.ValidationRunResponse;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.validation.ConfirmField;
import com.massmutual.cheque.validation.ConfirmationService;
import com.massmutual.cheque.validation.ValidationService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** M5: operator confirmation of OCR-read fields and the validation engine. Reads: any authenticated role. Writes: ADMIN, OPERATOR. */
@RestController
@RequestMapping("/api/v1/cheques/{id}")
public class ValidationController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ValidationController.class);

    private final ConfirmationService confirmations;
    private final ValidationService validation;
    private final com.massmutual.cheque.validation.FieldComparisonService comparison;
    private final com.massmutual.cheque.fraud.FraudAnalysisService analysis;
    private final com.massmutual.cheque.fraud.FraudProperties fraudProps;
    private final com.massmutual.cheque.validation.FieldValidationService fieldValidation;
    private final boolean autoAfterValidation;

    public ValidationController(ConfirmationService confirmations, ValidationService validation, com.massmutual.cheque.validation.FieldComparisonService comparison, com.massmutual.cheque.validation.FieldValidationService fieldValidation, com.massmutual.cheque.fraud.FraudAnalysisService analysis,
            com.massmutual.cheque.fraud.FraudProperties fraudProps, @org.springframework.beans.factory.annotation.Value("${app.fraud.auto-after-validation:false}") boolean autoAfterValidation) {
        this.confirmations = confirmations;
        this.validation = validation;
        this.comparison = comparison;
        this.fieldValidation = fieldValidation;
        this.analysis = analysis;
        this.fraudProps = fraudProps;
        this.autoAfterValidation = autoAfterValidation;
    }

    @GetMapping("/confirmations")
    public ConfirmationsResponse confirmations(@PathVariable UUID id) {
        return confirmations.get(id);
    }

    @PutMapping("/confirmations/{field}")
    @PreAuthorize("hasRole('OPERATOR')")
    public FieldState confirm(@PathVariable UUID id, @PathVariable String field, @RequestBody ConfirmationRequest body,
            Authentication authentication, HttpServletRequest request) {
        return confirmations.put(id, field(field), body, authentication.getName(), request.getRemoteAddr());
    }

    @GetMapping("/confirmations/{field}/history")
    @PreAuthorize("hasAnyRole('ADMIN','REVIEWER')")
    public List<HistoryEntry> confirmationHistory(@PathVariable UUID id, @PathVariable String field) {
        return confirmations.history(id, field(field));
    }

    @PostMapping("/validation")
    @PreAuthorize("hasRole('OPERATOR')")
    public ValidationRunResponse validate(@PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
        ValidationRunResponse out = validation.run(id, authentication.getName(), request.getRemoteAddr());
        autoFieldValidate(id, out, authentication.getName(), request.getRemoteAddr());
        autoAnalyse(id, out, authentication.getName(), request.getRemoteAddr());
        return out;
    }

    /** The eight-field comparison runs with every M5 validation (one workflow, no second pipeline). It can never fail the M5 response. */
    private void autoFieldValidate(UUID id, ValidationRunResponse out, String user, String ip) {
        if (out == null || !"COMPLETED".equals(out.status())) return;
        try {
            fieldValidation.run(id, user, ip);
        } catch (RuntimeException e) {
            log.warn("eight-field validation not stored type={}", e.getClass().getSimpleName());
        }
    }

    /**
     * Opt-in (app.fraud.auto-after-validation, default false): once M5 has COMPLETED, start ONE M6/M7 run. The run executes each enabled module on its own
     * (one module's error never stops another) and the database refuses a second concurrent run, so a repeat validation cannot start duplicates.
     * Nothing here can fail the validation response, and no decision is made.
     */
    private void autoAnalyse(UUID id, ValidationRunResponse out, String user, String ip) {
        boolean anyModule = java.util.Arrays.stream(com.massmutual.cheque.fraud.FraudModule.values()).anyMatch(fraudProps::enabled);
        if (!autoAfterValidation || !anyModule || out == null || !"COMPLETED".equals(out.status())) return;
        try {
            analysis.start(id, user, ip);
        } catch (ApiException e) {
            log.info("auto analysis not started code={}", e.getErrorCode()); // e.g. FRAUD_ANALYSIS_IN_PROGRESS: already running, nothing to do
        } catch (RuntimeException e) {
            log.warn("auto analysis failed to start type={}", e.getClass().getSimpleName());
        }
    }

    /** Read-only cross-check of this cheque's extracted values against the reference data that legitimately exists (see FieldComparisonService). */
    @GetMapping("/field-comparison")
    public com.massmutual.cheque.validation.FieldComparisonService.Comparison fieldComparison(@PathVariable UUID id) {
        return comparison.compare(id);
    }

    /** Runs (or re-uses, when nothing changed) the stored eight-field validation. OPERATOR only, like the M5 run. */
    @PostMapping("/field-validation")
    @PreAuthorize("hasRole('OPERATOR')")
    public com.massmutual.cheque.validation.FieldValidationService.Response runFieldValidation(@PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
        return fieldValidation.run(id, authentication.getName(), request.getRemoteAddr());
    }

    /** Latest stored eight-field validation; 204 when none has been run yet. */
    @GetMapping("/field-validation")
    public org.springframework.http.ResponseEntity<com.massmutual.cheque.validation.FieldValidationService.Response> latestFieldValidation(@PathVariable UUID id) {
        return fieldValidation.latest(id).map(org.springframework.http.ResponseEntity::ok).orElseGet(() -> org.springframework.http.ResponseEntity.noContent().build());
    }

    @GetMapping("/field-validation/history")
    @PreAuthorize("hasAnyRole('ADMIN','REVIEWER')")
    public List<com.massmutual.cheque.validation.FieldValidationService.Response> fieldValidationHistory(@PathVariable UUID id) {
        return fieldValidation.history(id);
    }

    @GetMapping("/validation")
    public ValidationRunResponse latest(@PathVariable UUID id) {
        return validation.latest(id);
    }

    @GetMapping("/validation/history")
    @PreAuthorize("hasAnyRole('ADMIN','REVIEWER')")
    public List<ValidationRunResponse> history(@PathVariable UUID id) {
        return validation.history(id);
    }

    private static ConfirmField field(String raw) {
        try {
            return ConfirmField.valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CONFIRMATION_FIELD_INVALID", "Unknown field.");
        }
    }
}
