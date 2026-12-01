package com.massmutual.cheque.fielddetect;

import com.massmutual.cheque.fielddetect.FieldDetectDtos.AbsenceRequest;
import com.massmutual.cheque.fielddetect.FieldDetectDtos.RunView;
import com.massmutual.cheque.fielddetect.FieldDetectDtos.Status;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** EXPERIMENTAL field localisation. Reads: any role. Detection and absence confirmation: OPERATOR/ADMIN only (a reviewer cannot confirm absence). */
@RestController
@RequestMapping("/api/v1")
public class FieldDetectController {
    private final FieldDetectService service;

    public FieldDetectController(FieldDetectService service) { this.service = service; }

    @GetMapping("/field-detection/status")
    public Status status() { return service.status(); }

    @PostMapping("/cheques/{id}/field-detection")
    @PreAuthorize("hasRole('OPERATOR')")
    public RunView run(@PathVariable UUID id, Authentication a, HttpServletRequest r) { return service.run(id, a.getName(), r.getRemoteAddr()); }

    @GetMapping("/cheques/{id}/field-detection")
    public RunView latest(@PathVariable UUID id) { return service.latest(id); }

    @PostMapping("/cheques/{id}/field-detection/absence")
    @PreAuthorize("hasRole('OPERATOR')")
    public RunView confirmAbsence(@PathVariable UUID id, @RequestBody AbsenceRequest body, Authentication a, HttpServletRequest r) {
        return service.confirmAbsence(id, body.field(), body.note(), a.getName(), r.getRemoteAddr());
    }

    @PostMapping("/cheques/{id}/field-detection/absence/{field}/revoke")
    @PreAuthorize("hasRole('OPERATOR')")
    public RunView revokeAbsence(@PathVariable UUID id, @PathVariable String field, Authentication a, HttpServletRequest r) { return service.revokeAbsence(id, field, a.getName(), r.getRemoteAddr()); }
}
