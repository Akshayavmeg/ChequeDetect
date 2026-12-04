package com.massmutual.cheque.controller;

import com.massmutual.cheque.review.AssessmentReportService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The Operator submits the complete assessment; the Reviewer and Admin read the same stored snapshot. Role rules are enforced here and in the service. */
@RestController
@RequestMapping("/api/v1/cheques/{id}/assessment-reports")
public class AssessmentReportController {

    public record SubmitRequest(String comment) {}

    private final AssessmentReportService service;

    public AssessmentReportController(AssessmentReportService service) { this.service = service; }

    @PostMapping
    @PreAuthorize("hasRole('OPERATOR')")
    public ResponseEntity<AssessmentReportService.Summary> submit(@PathVariable UUID id, @RequestBody(required = false) SubmitRequest body, Authentication auth, HttpServletRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.submit(id, body == null ? null : body.comment(), auth.getName(), req.getRemoteAddr()));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('OPERATOR','REVIEWER','ADMIN')")
    public List<AssessmentReportService.Summary> list(@PathVariable UUID id, Authentication auth, HttpServletRequest req) {
        return service.list(id, auth.getName(), req.getRemoteAddr());
    }

    @GetMapping("/{version}")
    @PreAuthorize("hasAnyRole('OPERATOR','REVIEWER','ADMIN')")
    public AssessmentReportService.Full get(@PathVariable UUID id, @PathVariable int version, Authentication auth, HttpServletRequest req) {
        return service.get(id, version, auth.getName(), req.getRemoteAddr());
    }
}
