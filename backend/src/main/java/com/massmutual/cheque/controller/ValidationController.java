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

    private final ConfirmationService confirmations;
    private final ValidationService validation;

    public ValidationController(ConfirmationService confirmations, ValidationService validation) {
        this.confirmations = confirmations;
        this.validation = validation;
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
        return validation.run(id, authentication.getName(), request.getRemoteAddr());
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
