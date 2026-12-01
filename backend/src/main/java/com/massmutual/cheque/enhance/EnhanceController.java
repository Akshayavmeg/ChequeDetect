package com.massmutual.cheque.enhance;

import com.massmutual.cheque.dto.ConfirmationDtos.FieldState;
import com.massmutual.cheque.enhance.EnhanceDtos.RunView;
import com.massmutual.cheque.enhance.EnhanceDtos.SelectPayee;
import com.massmutual.cheque.enhance.EnhanceDtos.Status;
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

/** EXPERIMENTAL OCR enhancement. Additive: the standard OCR and Dual-OCR endpoints are unchanged. Reads: any authenticated role. Writes: ADMIN, OPERATOR. */
@RestController
@RequestMapping("/api/v1")
public class EnhanceController {
    private final EnhanceService service;

    public EnhanceController(EnhanceService service) { this.service = service; }

    @GetMapping("/ocr-enhancement/status")
    public Status status() { return service.status(); }

    @PostMapping("/cheques/{id}/ocr-enhancement")
    @PreAuthorize("hasRole('OPERATOR')")
    public RunView run(@PathVariable UUID id, Authentication auth, HttpServletRequest request) { return service.run(id, auth.getName(), request.getRemoteAddr()); }

    @GetMapping("/cheques/{id}/ocr-enhancement")
    public RunView latest(@PathVariable UUID id) { return service.latest(id); }

    @PostMapping("/cheques/{id}/ocr-enhancement/payee-selection")
    @PreAuthorize("hasRole('OPERATOR')")
    public FieldState selectPayee(@PathVariable UUID id, @RequestBody SelectPayee body, Authentication auth, HttpServletRequest request) {
        return service.selectPayee(id, body, auth.getName(), request.getRemoteAddr());
    }
}
