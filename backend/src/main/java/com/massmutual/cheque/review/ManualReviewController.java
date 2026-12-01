package com.massmutual.cheque.review;

import com.massmutual.cheque.review.ReviewDtos.AssignRequest;
import com.massmutual.cheque.review.ReviewDtos.CaseDetail;
import com.massmutual.cheque.review.ReviewDtos.CaseSummary;
import com.massmutual.cheque.review.ReviewDtos.CompleteRequest;
import com.massmutual.cheque.review.ReviewDtos.DisputeRequest;
import com.massmutual.cheque.review.ReviewDtos.NoteRequest;
import com.massmutual.cheque.review.ReviewDtos.OpenRequest;
import com.massmutual.cheque.review.ReviewDtos.ResolveRequest;
import com.massmutual.cheque.review.ReviewDtos.Suggested;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** M9 manual review. RBAC: ADMIN monitors (queue, case detail) and assigns cases; REVIEWER works cases (claim, release, notes, disputes, outcome); OPERATOR and REVIEWER may refer a cheque. ADMIN never works a case. */
@RestController
@RequestMapping("/api/v1/manual-review")
public class ManualReviewController {
    private final ManualReviewService service;

    public ManualReviewController(ManualReviewService service) { this.service = service; }

    @GetMapping("/cases")
    @PreAuthorize("hasAnyRole('ADMIN','REVIEWER')")
    public List<CaseSummary> list(@RequestParam(required = false) String status, @RequestParam(defaultValue = "false") boolean mine, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size, Authentication a) { return service.list(status, mine, a.getName(), page, size); }

    @GetMapping("/suggested")
    @PreAuthorize("hasAnyRole('ADMIN','REVIEWER')")
    public List<Suggested> suggested() { return service.suggested(); }

    @PostMapping("/cheques/{chequeId}/case")
    @PreAuthorize("hasAnyRole('REVIEWER','OPERATOR')")
    public CaseSummary open(@PathVariable UUID chequeId, @RequestBody(required = false) OpenRequest body, Authentication a, HttpServletRequest r) {
        return service.open(chequeId, body == null ? null : body.reason(), a.getName(), r.getRemoteAddr());
    }

    @GetMapping("/cases/{caseId}")
    @PreAuthorize("hasAnyRole('ADMIN','REVIEWER')")
    public CaseDetail detail(@PathVariable UUID caseId, Authentication a, HttpServletRequest r) { return service.detail(caseId, a.getName(), r.getRemoteAddr()); }

    @PostMapping("/cases/{caseId}/claim")
    @PreAuthorize("hasRole('REVIEWER')")
    public CaseSummary claim(@PathVariable UUID caseId, Authentication a, HttpServletRequest r) { return service.claim(caseId, a.getName(), r.getRemoteAddr()); }

    @PostMapping("/cases/{caseId}/assign")
    @PreAuthorize("hasRole('ADMIN')")
    public CaseSummary assign(@PathVariable UUID caseId, @RequestBody AssignRequest body, Authentication a, HttpServletRequest r) { return service.assign(caseId, body.assignee(), a.getName(), r.getRemoteAddr()); }

    @PostMapping("/cases/{caseId}/release")
    @PreAuthorize("hasRole('REVIEWER')")
    public CaseSummary release(@PathVariable UUID caseId, Authentication a, HttpServletRequest r) { return service.release(caseId, a.getName(), r.getRemoteAddr()); }

    @PostMapping("/cases/{caseId}/notes")
    @PreAuthorize("hasRole('REVIEWER')")
    public CaseSummary note(@PathVariable UUID caseId, @RequestBody NoteRequest body, Authentication a, HttpServletRequest r) { return service.note(caseId, body.text(), a.getName(), r.getRemoteAddr()); }

    @PostMapping("/cases/{caseId}/disputes")
    @PreAuthorize("hasRole('REVIEWER')")
    public CaseSummary dispute(@PathVariable UUID caseId, @RequestBody DisputeRequest body, Authentication a, HttpServletRequest r) { return service.dispute(caseId, body.field(), body.reason(), a.getName(), r.getRemoteAddr()); }

    @PostMapping("/cases/{caseId}/disputes/resolve")
    @PreAuthorize("hasRole('REVIEWER')")
    public CaseSummary resolve(@PathVariable UUID caseId, @RequestBody ResolveRequest body, Authentication a, HttpServletRequest r) { return service.resolveDispute(caseId, body.field(), body.resolution(), a.getName(), r.getRemoteAddr()); }

    @PostMapping("/cases/{caseId}/complete")
    @PreAuthorize("hasRole('REVIEWER')")
    public CaseSummary complete(@PathVariable UUID caseId, @RequestBody CompleteRequest body, Authentication a, HttpServletRequest r) {
        return service.complete(caseId, body.outcome(), body.comment(), body.expectedVersion(), a.getName(), r.getRemoteAddr());
    }
}
