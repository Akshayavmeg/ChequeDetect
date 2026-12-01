package com.massmutual.cheque.controller;

import com.massmutual.cheque.decision.DecisionService;
import com.massmutual.cheque.dto.DecisionDtos.DecisionView;
import com.massmutual.cheque.dto.DecisionDtos.ReferralView;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** M8 decision endpoints (design section 4). Compute and detail: ADMIN and REVIEWER. The referral status is neutral and open to any authenticated role. */
@RestController
@RequestMapping("/api/v1/cheques/{id}")
public class DecisionController {
    private final DecisionService service;

    public DecisionController(DecisionService service) { this.service = service; }

    @PostMapping("/decision")
    @PreAuthorize("hasRole('REVIEWER')")
    public DecisionView compute(@PathVariable UUID id, Authentication auth, HttpServletRequest req) {
        return service.compute(id, auth.getName(), req.getRemoteAddr());
    }

    @GetMapping("/decision")
    @PreAuthorize("hasAnyRole('ADMIN','REVIEWER')")
    public DecisionView latest(@PathVariable UUID id, Authentication auth, HttpServletRequest req) {
        return service.latest(id, auth.getName(), req.getRemoteAddr());
    }

    @GetMapping("/decision/history")
    @PreAuthorize("hasAnyRole('ADMIN','REVIEWER')")
    public List<DecisionView> history(@PathVariable UUID id, Authentication auth, HttpServletRequest req) {
        return service.history(id, auth.getName(), req.getRemoteAddr());
    }

    @GetMapping("/decision-referral")
    public ReferralView referral(@PathVariable UUID id) {
        return service.referral(id);
    }
}
