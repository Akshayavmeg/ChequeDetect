package com.massmutual.cheque.controller;

import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.repository.ReferenceChequeRecordRepository;
import com.massmutual.cheque.validation.reference.ReferenceDataImporter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** ADMIN-only management of historical reference data. The import reads the configured workbook (never writes it) and is idempotent. */
@RestController
@RequestMapping("/api/v1/admin/reference-data")
@PreAuthorize("hasRole('ADMIN')")
public class ReferenceDataController {

    public record SummaryRow(String dataset, String provenance, String split, long records) {}

    private final ReferenceDataImporter importer;
    private final ReferenceChequeRecordRepository repo;
    private final String workbookPath;

    public ReferenceDataController(ReferenceDataImporter importer, ReferenceChequeRecordRepository repo, @Value("${app.reference-data.workbook-path:}") String workbookPath) {
        this.importer = importer;
        this.repo = repo;
        this.workbookPath = workbookPath;
    }

    @PostMapping("/visual-transcription/import")
    public ReferenceDataImporter.ImportResult importVisual() {
        if (workbookPath == null || workbookPath.isBlank()) throw new ApiException(HttpStatus.CONFLICT, "REFERENCE_WORKBOOK_NOT_CONFIGURED", "No reference workbook location is configured (app.reference-data.workbook-path).");
        return importer.importVisualTranscription(Path.of(workbookPath));
    }

    @GetMapping("/summary")
    public List<SummaryRow> summary() {
        List<SummaryRow> out = new ArrayList<>();
        for (Object[] r : repo.summary()) out.add(new SummaryRow((String) r[0], (String) r[1], (String) r[2], ((Number) r[3]).longValue()));
        return out;
    }
}
