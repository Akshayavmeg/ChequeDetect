package com.massmutual.cheque.controller;

import com.massmutual.cheque.signature.SignatureAnalysisService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.node.ObjectNode;

/** Signature extraction, reference retrieval by account number and Siamese comparison. A review aid: it never approves, rejects or pays anything. */
@RestController
@RequestMapping("/api/v1/cheques/{id}/signature-analysis")
public class SignatureAnalysisController {

    private final SignatureAnalysisService service;

    public SignatureAnalysisController(SignatureAnalysisService service) { this.service = service; }

    @PostMapping
    @PreAuthorize("hasAnyRole('OPERATOR','REVIEWER','ADMIN')")
    public ObjectNode run(@PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
        boolean operator = authentication.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_OPERATOR"));
        return service.analyze(id, authentication.getName(), request.getRemoteAddr(), operator);
    }
}
