package com.massmutual.cheque.dualocr;

import com.massmutual.cheque.dto.ConfirmationDtos.ConfirmationRequest;
import com.massmutual.cheque.dto.ConfirmationDtos.FieldState;
import com.massmutual.cheque.dualocr.DualOcrDtos.Model;
import com.massmutual.cheque.dualocr.DualOcrDtos.RunView;
import com.massmutual.cheque.dualocr.DualOcrDtos.SelectRequest;
import com.massmutual.cheque.dualocr.DualOcrDtos.SelectionView;
import com.massmutual.cheque.dualocr.DualOcrDtos.Side;
import com.massmutual.cheque.dualocr.DualOcrDtos.Status;
import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.exception.InvalidCredentialsException;
import com.massmutual.cheque.ocr.OcrClientException;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.storage.FileStorageService;
import com.massmutual.cheque.validation.ConfirmField;
import com.massmutual.cheque.validation.ConfirmationService;
import com.massmutual.cheque.validation.OcrSource;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * EXPERIMENTAL side-by-side comparison of the PP-OCRv5 baseline and the PP-OCRv6 Small candidate on the same cheque and the same detections.
 * It never replaces the production OCR record, never merges or ranks the two outputs, and never writes a field value on its own: a value only
 * enters the system when an operator picks it, and that goes through the existing confirmation workflow (ConfirmationService, versioned and audited).
 * Never logs file contents, OCR text or values: only ids, codes and exception class names.
 */
@Service
public class DualOcrService {
    private static final Logger log = LoggerFactory.getLogger(DualOcrService.class);
    static final String NOTICE = "Experimental comparison. Neither output is verified. Confidence values are per-model recognition scores: they are not comparable between models "
            + "and do not show which reading is correct. Nothing is selected until an operator confirms a value.";
    private static final Map<ConfirmField, String> OCR_KEY = Map.of(ConfirmField.ACCOUNT_NUMBER, "accountNumber", ConfirmField.PAYEE_NAME, "payeeName",
            ConfirmField.CHEQUE_DATE, "chequeDate", ConfirmField.AMOUNT, "amountNumeric", ConfirmField.AMOUNT_WORDS, "amountWords",
            ConfirmField.BANK_NAME, "bankName", ConfirmField.CHEQUE_NUMBER, "chequeNumber", ConfirmField.IFSC, "ifsc");

    private final DualOcrProperties props;
    private final DualOcrClient client;
    private final DualOcrResponseValidator validator;
    private final DualOcrRunRepository runs;
    private final DualOcrResultRepository results;
    private final DualOcrSelectionRepository selections;
    private final OcrSource ocrSource;
    private final ConfirmationService confirmations;
    private final FileStorageService storage;
    private final AuditLogRepository audit;
    private final UserRepository users;
    private final ObjectMapper mapper;
    private final TransactionTemplate tx;
    private final AtomicBoolean busy = new AtomicBoolean(false); // the experimental service handles one image at a time

    public DualOcrService(DualOcrProperties props, DualOcrClient client, DualOcrResponseValidator validator, DualOcrRunRepository runs, DualOcrResultRepository results,
            DualOcrSelectionRepository selections, OcrSource ocrSource, ConfirmationService confirmations, FileStorageService storage, AuditLogRepository audit,
            UserRepository users, ObjectMapper mapper, PlatformTransactionManager txManager) {
        this.props = props; this.client = client; this.validator = validator; this.runs = runs; this.results = results; this.selections = selections;
        this.ocrSource = ocrSource; this.confirmations = confirmations; this.storage = storage; this.audit = audit; this.users = users; this.mapper = mapper;
        this.tx = new TransactionTemplate(txManager);
    }

    public Status status() {
        return new Status(props.enabled(), DualOcrResponseValidator.ARCHITECTURE, "PP-OCRv5 Mobile recogniser (baseline)", "PP-OCRv6 Small recogniser (experimental)");
    }

    /** Runs the comparison now (synchronously) and stores both outputs independently. Needs the cheque's normal OCR to be complete first. */
    public RunView run(UUID chequeId, String username, String ip) {
        requireEnabled();
        User user = user(username);
        Cheque cheque = ocrSource.loadCompleted(chequeId).cheque(); // 409 OCR_NOT_COMPLETED otherwise: the standard workflow comes first and is untouched
        if (!busy.compareAndSet(false, true)) throw new ApiException(HttpStatus.CONFLICT, "DUAL_OCR_BUSY", "A comparison is already running. Please try again shortly.");
        OffsetDateTime started = OffsetDateTime.now();
        try {
            byte[] data = storage.read(cheque.getImagePath());
            if (!sha256(data).equals(cheque.getFileSha256())) throw new OcrClientException("STORED_FILE_INTEGRITY_FAILED");
            JsonNode n = validator.validate(client.extract(data), cheque.getFileSha256()); // also proves both results belong to this file
            UUID runId = tx.execute(s -> {
                int number = runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId).map(r -> r.getRunNumber() + 1).orElse(1);
                DualOcrRun run = runs.saveAndFlush(DualOcrRun.completed(chequeId, number, user.getId(), n.get("architecture").asString(), cheque.getFileSha256(),
                        n.get("sharedDetection").toString(), n.get("processingMs").asInt(), started));
                for (String role : new String[] {"baseline", "candidate"}) {
                    JsonNode x = n.get(role), m = n.get("models").get(role);
                    results.save(new DualOcrResult(run.getId(), role.toUpperCase(), m.get("recogniser").asString(), version(m), m.get("recogniserSha256").asString(),
                            m.get("detector").asString(), m.get("detectorSha256").asString(), x.get("engineUsed").asString(), x.toString(),
                            x.get("manualReview").get("recommended").asBoolean()));
                }
                audit.save(new AuditLog("CHEQUE", chequeId, "DUAL_OCR_COMPARED", user.getId(), "{\"runNumber\":%d,\"architecture\":\"%s\"}".formatted(number, run.getArchitecture()), ip));
                return run.getId();
            });
            return view(chequeId, runs.findById(runId).orElseThrow());
        } catch (OcrClientException e) {
            record(chequeId, user.getId(), e.getCode(), started, ip);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "DUAL_OCR_FAILED", "The experimental comparison could not be completed (" + e.getCode() + ").");
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("Dual OCR failed for cheque {}: {}", chequeId, e.getClass().getSimpleName()); // class only, never content
            record(chequeId, user.getId(), "DUAL_OCR_INTERNAL_ERROR", started, ip);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DUAL_OCR_FAILED", "The experimental comparison could not be completed.");
        } finally {
            busy.set(false);
        }
    }

    private void record(UUID chequeId, UUID userId, String code, OffsetDateTime started, String ip) {
        try {
            tx.executeWithoutResult(s -> {
                int number = runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId).map(r -> r.getRunNumber() + 1).orElse(1);
                runs.save(DualOcrRun.failed(chequeId, number, userId, DualOcrResponseValidator.ARCHITECTURE, code, started));
                audit.save(new AuditLog("CHEQUE", chequeId, "DUAL_OCR_FAILED", userId, "{\"errorCode\":\"%s\"}".formatted(code), ip));
            });
        } catch (RuntimeException e) {
            log.error("Could not record the failed dual OCR run for cheque {}: {}", chequeId, e.getClass().getSimpleName());
        }
    }

    @Transactional(readOnly = true)
    public RunView latest(UUID chequeId) {
        if (!props.enabled()) return empty(chequeId, "DISABLED");
        ocrSource.cheque(chequeId); // 404 for an unknown cheque
        return runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId).map(r -> view(chequeId, r)).orElseGet(() -> empty(chequeId, "NOT_RUN"));
    }

    /**
     * The operator picks a value. BASELINE/CANDIDATE: the SERVER copies that model's stored reading (the client cannot supply it); MANUAL: the operator's own typed value.
     * Either way the value is saved through the existing confirmation workflow as a correction (same validation, versioning, conflict check and audit), the original
     * OCR outputs stay untouched, and the pick is recorded with its source. Only the latest run can be used, so a stale screen cannot select from an old comparison.
     */
    @Transactional
    public FieldState select(UUID chequeId, SelectRequest req, String username, String ip) {
        requireEnabled();
        User user = user(username);
        if (req == null || req.runId() == null || req.field() == null || req.source() == null || req.expectedVersion() == null) throw invalid("A run, field, source and expectedVersion are required.");
        ConfirmField field;
        try { field = ConfirmField.valueOf(req.field()); } catch (IllegalArgumentException e) { throw invalid("Unknown field."); }
        DualOcrRun run = runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "DUAL_OCR_NOT_RUN", "No comparison has been run for this cheque."));
        if (!run.getId().equals(req.runId()) || !"COMPLETED".equals(run.getStatus())) throw new ApiException(HttpStatus.CONFLICT, "DUAL_OCR_RUN_STALE", "A newer comparison exists. Reload and try again.");
        String value;
        switch (req.source()) {
            case "BASELINE", "CANDIDATE" -> {
                String key = OCR_KEY.get(field);
                if (key == null) throw invalid("This field has no OCR reading to choose from.");
                DualOcrResult r = results.findByRunId(run.getId()).stream().filter(x -> x.getRole().equals(req.source())).findFirst().orElseThrow();
                JsonNode f = mapper.readTree(r.getPayload()).get("fields").get(key);
                if (!"DETECTED".equals(f.get("status").asString()) || f.get("value").isNull()) throw new ApiException(HttpStatus.CONFLICT, "NO_VALUE_FROM_SOURCE", "That model did not read a value for this field.");
                value = f.get("value").asString();
            }
            case "MANUAL" -> {
                if (req.value() == null || req.value().isBlank()) throw invalid("A value is required.");
                value = req.value();
            }
            default -> throw invalid("Unknown source.");
        }
        FieldState state = confirmations.put(chequeId, field, new ConfirmationRequest("CORRECT", value, req.expectedVersion()), username, ip);
        selections.save(new DualOcrSelection(run.getId(), chequeId, field.name(), req.source(), state.current().version(), user.getId()));
        audit.save(new AuditLog("CHEQUE", chequeId, "DUAL_OCR_VALUE_SELECTED", user.getId(),
                "{\"field\":\"%s\",\"source\":\"%s\",\"runNumber\":%d,\"version\":%d}".formatted(field.name(), req.source(), run.getRunNumber(), state.current().version()), ip));
        return state;
    }

    private RunView view(UUID chequeId, DualOcrRun r) {
        if ("FAILED".equals(r.getStatus())) {
            return new RunView(chequeId, "FAILED", r.getId(), r.getRunNumber(), r.getArchitecture(), r.getStartedAt(), r.getCompletedAt(), r.getErrorCode(), null, null, null, List.of(), NOTICE);
        }
        Map<String, DualOcrResult> byRole = new java.util.HashMap<>();
        results.findByRunId(r.getId()).forEach(x -> byRole.put(x.getRole(), x));
        List<SelectionView> sel = selections.findByRunIdOrderBySelectedAtAsc(r.getId()).stream()
                .map(s -> new SelectionView(s.getField(), s.getSource(), s.getConfirmationVersion(), users.findById(s.getSelectedBy()).map(User::getUsername).orElse("unknown"), s.getSelectedAt())).toList();
        return new RunView(chequeId, "COMPLETED", r.getId(), r.getRunNumber(), r.getArchitecture(), r.getStartedAt(), r.getCompletedAt(), null,
                side(byRole.get("BASELINE")), side(byRole.get("CANDIDATE")), mapper.readTree(r.getSharedDetection()), sel, NOTICE);
    }

    private Side side(DualOcrResult x) {
        String[] v = x.getModelVersion().split("\\|", 2);
        return new Side(new Model(x.getModelName(), x.getModelHash(), x.getDetectorName(), x.getDetectorHash(), v[0], v.length > 1 ? v[1] : null, x.getEngineUsed()), mapper.readTree(x.getPayload()));
    }

    private static String version(JsonNode m) {
        return "paddleocr " + m.get("paddleocrVersion").asString() + (m.hasNonNull("note") ? "|" + m.get("note").asString() : "");
    }

    private RunView empty(UUID chequeId, String status) {
        return new RunView(chequeId, status, null, null, null, null, null, null, null, null, null, List.of(), NOTICE);
    }

    private void requireEnabled() {
        if (!props.enabled()) throw new ApiException(HttpStatus.CONFLICT, "DUAL_OCR_DISABLED", "The experimental Dual-OCR comparison is not enabled.");
    }

    private User user(String username) {
        return users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).orElseThrow(() -> new InvalidCredentialsException("Unknown user."));
    }

    private static ApiException invalid(String msg) { return new ApiException(HttpStatus.BAD_REQUEST, "DUAL_OCR_REQUEST_INVALID", msg); }

    private static String sha256(byte[] data) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
