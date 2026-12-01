package com.massmutual.cheque.progress;

import com.massmutual.cheque.dto.ValidationRunResponse;
import com.massmutual.cheque.dualocr.DualOcrProperties;
import com.massmutual.cheque.dualocr.DualOcrService;
import com.massmutual.cheque.enhance.EnhanceProperties;
import com.massmutual.cheque.enhance.EnhanceService;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.fielddetect.FieldDetectProperties;
import com.massmutual.cheque.fielddetect.FieldDetectService;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.validation.ValidationService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-cheque processing progress, derived ONLY from persisted state (the cheque status and the stored latest run of each stage). Nothing is simulated: the percentage is the
 * number of COMPLETED stages over the stages that are enabled, so it cannot reach 100 until every enabled stage has its result saved. A disabled stage is SKIPPED and not counted.
 * A stage that is executing in this process is RUNNING (OCR and enhancement expose that; the others only change when their saved result appears, so they stay PENDING until then).
 * Read-only: it starts nothing and writes nothing (no audit row).
 */
@Service
public class ProgressService {
    public record Stage(String key, String label, String status, String errorCode, boolean retryable) {}
    public record Progress(UUID chequeId, int percent, String currentStage, boolean allDone, boolean anyFailed, List<Stage> stages) {}

    private final ChequeRepository cheques;
    private final OcrExtractionRepository extractions;
    private final DualOcrProperties dualProps;
    private final EnhanceProperties enhanceProps;
    private final FieldDetectProperties detectProps;
    private final DualOcrService dual;
    private final EnhanceService enhance;
    private final FieldDetectService detect;
    private final ValidationService validation;

    public ProgressService(ChequeRepository cheques, OcrExtractionRepository extractions, DualOcrProperties dualProps, EnhanceProperties enhanceProps, FieldDetectProperties detectProps,
            DualOcrService dual, EnhanceService enhance, FieldDetectService detect, ValidationService validation) {
        this.cheques = cheques; this.extractions = extractions; this.dualProps = dualProps; this.enhanceProps = enhanceProps; this.detectProps = detectProps;
        this.dual = dual; this.enhance = enhance; this.detect = detect; this.validation = validation;
    }

    @Transactional(readOnly = true)
    public Progress get(UUID chequeId) {
        Cheque c = cheques.findById(chequeId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Cheque not found."));
        List<Stage> s = new ArrayList<>();
        s.add(new Stage("UPLOAD", "Upload saved", "COMPLETED", null, false)); // the cheque row exists, so the file is stored
        boolean ocrDone = "OCR_COMPLETED".equals(c.getStatus());
        String ocrStatus = switch (c.getStatus()) { case "OCR_COMPLETED" -> "COMPLETED"; case "OCR_PROCESSING" -> "RUNNING"; case "OCR_FAILED" -> "FAILED"; default -> "PENDING"; };
        String ocrErr = "FAILED".equals(ocrStatus) ? extractions.findByChequeId(chequeId).map(e -> e.getErrorCode()).orElse("OCR_FAILED") : null;
        s.add(new Stage("OCR", "Reading the cheque (PaddleOCR PP-OCRv5)", ocrStatus, ocrErr, "FAILED".equals(ocrStatus)));
        s.add(stage("DUAL_OCR", "Dual-OCR comparison (experimental)", dualProps.enabled(), () -> { var r = dual.latest(chequeId); return from(r.status(), r.errorCode()); }, ocrDone));
        s.add(stage("ENHANCEMENT", "OCR enhancement (experimental)", enhanceProps.enabled(), () -> { var r = enhance.latest(chequeId); return from(r.status(), r.errorCode()); }, ocrDone));
        s.add(stage("FIELD_LOCALISATION", "Field localisation (experimental)", detectProps.enabled(), () -> { var r = detect.latest(chequeId); return from(r.status(), r.errorCode()); }, ocrDone));
        s.add(stage("VALIDATION", "Validation", true, () -> { ValidationRunResponse v = validation.latest(chequeId); return from(v.status(), null); }, ocrDone));
        long counted = s.stream().filter(x -> !"SKIPPED".equals(x.status())).count();
        long done = s.stream().filter(x -> "COMPLETED".equals(x.status())).count();
        int pct = counted == 0 ? 0 : (int) (done * 100 / counted);
        String cur = s.stream().filter(x -> "RUNNING".equals(x.status())).map(Stage::key).findFirst().orElse(s.stream().filter(x -> "PENDING".equals(x.status()) || "FAILED".equals(x.status())).map(Stage::key).findFirst().orElse(null));
        return new Progress(chequeId, pct, cur, done == counted, s.stream().anyMatch(x -> "FAILED".equals(x.status())), s);
    }

    private record R(String status, String err) {}

    private static R from(String status, String err) {
        return switch (status) { case "COMPLETED" -> new R("COMPLETED", null); case "RUNNING" -> new R("RUNNING", null); case "FAILED", "ERROR" -> new R("FAILED", err == null ? "FAILED" : err); default -> new R("PENDING", null); };
    }

    /** a stage whose predecessor (OCR) is not finished is PENDING without being queried */
    private Stage stage(String key, String label, boolean enabled, Supplier<R> read, boolean ocrDone) {
        if (!enabled) return new Stage(key, label, "SKIPPED", null, false);
        if (!ocrDone) return new Stage(key, label, "PENDING", null, false);
        try { R r = read.get(); return new Stage(key, label, r.status(), r.err(), "FAILED".equals(r.status())); }
        catch (RuntimeException e) { return new Stage(key, label, "FAILED", "STATUS_UNAVAILABLE", true); }
    }
}
