package com.massmutual.cheque.controller;

import com.massmutual.cheque.dto.FraudDtos.ReferralView;
import com.massmutual.cheque.dto.FraudDtos.RunView;
import com.massmutual.cheque.fraud.FraudAnalysisService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * M6 fraud-analysis API. Detail, history and the cheque image are ADMIN/REVIEWER only, enforced here (not just in the UI).
 * The neutral referral status is the only fraud-related read open to OPERATOR.
 */
@RestController
@RequestMapping("/api/v1/cheques/{id}")
public class FraudController {

    private final FraudAnalysisService service;

    public FraudController(FraudAnalysisService service) { this.service = service; }

    @PostMapping("/fraud-analysis")
    @PreAuthorize("hasAnyRole('OPERATOR','REVIEWER')")
    public ResponseEntity<RunView> start(@PathVariable UUID id, Authentication auth, HttpServletRequest req) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(service.start(id, auth.getName(), req.getRemoteAddr()));
    }

    @GetMapping("/fraud-analysis")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR','REVIEWER')")
    public RunView latest(@PathVariable UUID id, Authentication auth, HttpServletRequest req) {
        return service.latest(id, auth.getName(), req.getRemoteAddr());
    }

    @GetMapping("/fraud-analysis/history")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR','REVIEWER')")
    public List<RunView> history(@PathVariable UUID id, Authentication auth, HttpServletRequest req) {
        return service.history(id, auth.getName(), req.getRemoteAddr());
    }

    /** Neutral M6/M7 stage status for the workflow stepper. Every role; no indicator or evidence detail. */
    @GetMapping("/analysis-status")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR','REVIEWER')")
    public FraudAnalysisService.Stages stages(@PathVariable UUID id,
            @org.springframework.beans.factory.annotation.Value("${app.fraud.auto-after-validation:false}") boolean auto) {
        return service.stages(id, auto);
    }

    @GetMapping("/fraud-referral")
    public ReferralView referral(@PathVariable UUID id) {
        return service.referral(id);
    }

    /**
     * The original upload (evidence view and OCR field highlighting). ADMIN and REVIEWER: any cheque. OPERATOR: only a cheque they uploaded (403 otherwise).
     * Authenticated, audited, never cached, never public.
     */
    @GetMapping("/image")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR','REVIEWER')")
    public ResponseEntity<byte[]> image(@PathVariable UUID id, Authentication auth, HttpServletRequest req) {
        boolean ownOnly = auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("ROLE_REVIEWER"));
        FraudAnalysisService.ImageBytes img = service.image(id, auth.getName(), req.getRemoteAddr(), ownOnly);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(img.contentType()))
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"cheque." + img.extension() + "\"")
                .body(img.bytes());
    }
}
