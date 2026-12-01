package com.massmutual.cheque.dualocr;

import com.massmutual.cheque.dto.ConfirmationDtos.FieldState;
import com.massmutual.cheque.dualocr.DualOcrDtos.RunView;
import com.massmutual.cheque.dualocr.DualOcrDtos.SelectRequest;
import com.massmutual.cheque.dualocr.DualOcrDtos.Status;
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

/** EXPERIMENTAL Dual-OCR comparison. Additive: the standard OCR endpoints and their nine-key response are unchanged. Reads: any authenticated role. Writes: ADMIN, OPERATOR. */
@RestController
@RequestMapping("/api/v1")
public class DualOcrController {
    private final DualOcrService service;

    public DualOcrController(DualOcrService service) { this.service = service; }

    @GetMapping("/dual-ocr/status")
    public Status status() { return service.status(); }

    @PostMapping("/cheques/{id}/dual-ocr")
    @PreAuthorize("hasRole('OPERATOR')")
    public RunView run(@PathVariable UUID id, Authentication auth, HttpServletRequest request) { return service.run(id, auth.getName(), request.getRemoteAddr()); }

    @GetMapping("/cheques/{id}/dual-ocr")
    public RunView latest(@PathVariable UUID id) { return service.latest(id); }

    @PostMapping("/cheques/{id}/dual-ocr/selections")
    @PreAuthorize("hasRole('OPERATOR')")
    public FieldState select(@PathVariable UUID id, @RequestBody SelectRequest body, Authentication auth, HttpServletRequest request) {
        return service.select(id, body, auth.getName(), request.getRemoteAddr());
    }
}
