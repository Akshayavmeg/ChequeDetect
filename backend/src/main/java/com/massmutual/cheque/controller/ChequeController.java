package com.massmutual.cheque.controller;

import com.massmutual.cheque.dto.ChequePage;
import com.massmutual.cheque.dto.ChequeResponse;
import com.massmutual.cheque.dto.OcrResultResponse;
import com.massmutual.cheque.service.ChequeService;
import com.massmutual.cheque.service.OcrService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/cheques")
public class ChequeController {

    private final ChequeService chequeService;
    private final OcrService ocrService;

    public ChequeController(ChequeService chequeService, OcrService ocrService) {
        this.chequeService = chequeService;
        this.ocrService = ocrService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('OPERATOR')")
    public ResponseEntity<ChequeResponse> upload(
            @RequestParam("file") MultipartFile file, Authentication authentication, HttpServletRequest request) {
        ChequeResponse created = chequeService.upload(file, authentication.getName(), request.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping
    public ChequePage list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return chequeService.list(page, size);
    }

    public record DeleteRequest(String reason) {}

    /** Global soft delete by the uploading Operator. The cheque disappears for every user and module; the audit trail is kept. */
    @org.springframework.web.bind.annotation.DeleteMapping("/{id}")
    @PreAuthorize("hasRole('OPERATOR')")
    public ResponseEntity<Void> delete(@PathVariable UUID id, @org.springframework.web.bind.annotation.RequestBody(required = false) DeleteRequest body, Authentication authentication, HttpServletRequest request) {
        chequeService.delete(id, body == null ? null : body.reason(), authentication.getName(), request.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}")
    public ChequeResponse get(@PathVariable UUID id) {
        return chequeService.get(id);
    }

    /** Starts (or retries) OCR. 202: runs in the background; poll GET /{id}/ocr. 409 if already running or completed. */
    @PostMapping("/{id}/ocr")
    @PreAuthorize("hasRole('OPERATOR')")
    public ResponseEntity<ChequeResponse> startOcr(@PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
        ocrService.start(id, authentication.getName(), request.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(chequeService.get(id));
    }

    @GetMapping("/{id}/ocr")
    public OcrResultResponse ocrResult(@PathVariable UUID id) {
        return ocrService.result(id);
    }
}
