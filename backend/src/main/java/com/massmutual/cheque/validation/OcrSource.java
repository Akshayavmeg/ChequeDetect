package com.massmutual.cheque.validation;

import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.OcrExtraction;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.exception.NotFoundException;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Loads a cheque with its completed OCR extraction (read-only). Validation and confirmation need OCR_COMPLETED. */
@Component
public class OcrSource {

    public record Loaded(Cheque cheque, OcrExtraction extraction, OcrView view) {}

    private final ChequeRepository cheques;
    private final OcrExtractionRepository extractions;
    private final ObjectMapper mapper;

    public OcrSource(ChequeRepository cheques, OcrExtractionRepository extractions, ObjectMapper mapper) {
        this.cheques = cheques;
        this.extractions = extractions;
        this.mapper = mapper;
    }

    public Cheque cheque(UUID id) {
        return cheques.findById(id).orElseThrow(() -> new NotFoundException("Cheque not found."));
    }

    /** @throws ApiException 409 OCR_NOT_COMPLETED when the cheque has no completed extraction */
    public Loaded loadCompleted(UUID id) {
        Cheque c = cheque(id);
        OcrExtraction e = extractions.findByChequeId(id).orElse(null);
        if (!"OCR_COMPLETED".equals(c.getStatus()) || e == null || e.getPayload() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "OCR_NOT_COMPLETED", "OCR has not completed for this cheque.");
        }
        return new Loaded(c, e, OcrView.parse(e.getPayload(), e.getProcessedAt(), mapper));
    }
}
