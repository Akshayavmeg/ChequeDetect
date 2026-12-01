package com.massmutual.cheque.progress;

import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only processing progress of one cheque. Any authenticated role (the cheque image and OCR status are already readable by all roles). */
@RestController
@RequestMapping("/api/v1/cheques")
public class ProgressController {
    private final ProgressService service;
    public ProgressController(ProgressService service) { this.service = service; }

    @GetMapping("/{id}/progress")
    public ProgressService.Progress get(@PathVariable UUID id) { return service.get(id); }
}
