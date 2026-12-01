package com.massmutual.cheque.enhance;

import com.massmutual.cheque.dto.ConfirmationDtos.ConfirmationRequest;
import com.massmutual.cheque.dto.ConfirmationDtos.FieldState;
import com.massmutual.cheque.enhance.EnhanceDtos.RunView;
import com.massmutual.cheque.enhance.EnhanceDtos.SelectPayee;
import com.massmutual.cheque.enhance.EnhanceDtos.Status;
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
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * EXPERIMENTAL enhancement pipeline workflow. It never replaces or edits the production OCR record or the Dual-OCR runs, never merges outputs, and never writes a field value: a payee
 * value only enters the system when an operator picks a candidate, and that goes through the existing confirmation workflow. No database migration: each run's complete result (raw lines per
 * model and variant, Tesseract raw output, anchors, ranked candidates with explanations) is stored UNMODIFIED as a JSON file on the cheque storage volume, and the audit log holds
 * its path, hash and counts (never values). Never logs file contents, OCR text or values.
 */
@Service
public class EnhanceService {
    private static final Logger log = LoggerFactory.getLogger(EnhanceService.class);
    static final String RUN = "OCR_ENHANCEMENT_RUN", FAILED = "OCR_ENHANCEMENT_FAILED", SELECTED = "OCR_ENHANCEMENT_PAYEE_SELECTED";
    static final String NOTICE = "Experimental. Candidates are ranked by a transparent, uncalibrated score that orders them for a person: it is not a probability of being correct and not a fraud score. "
            + "Nothing is selected or confirmed until an operator chooses a value.";

    private final EnhanceProperties props;
    private final EnhanceClient client;
    private final EnhanceResponseValidator validator;
    private final OcrSource ocrSource;
    private final ConfirmationService confirmations;
    private final FileStorageService storage;
    private final AuditLogRepository audit;
    private final UserRepository users;
    private final ObjectMapper mapper;
    private final AtomicBoolean busy = new AtomicBoolean(false); // the experimental service handles one image at a time
    private final Set<UUID> running = ConcurrentHashMap.newKeySet();

    public EnhanceService(EnhanceProperties props, EnhanceClient client, EnhanceResponseValidator validator, OcrSource ocrSource, ConfirmationService confirmations,
            FileStorageService storage, AuditLogRepository audit, UserRepository users, ObjectMapper mapper) {
        this.props = props; this.client = client; this.validator = validator; this.ocrSource = ocrSource; this.confirmations = confirmations;
        this.storage = storage; this.audit = audit; this.users = users; this.mapper = mapper;
    }

    public Status status() {
        return new Status(props.enabled(), props.preprocessingEnabled(), props.tesseractEnabled(), props.effectiveVariants());
    }

    /** Runs the pipeline now (synchronously) on a cheque whose standard OCR is complete, stores the result, and returns it. */
    public RunView run(UUID chequeId, String username, String ip) {
        requireEnabled();
        User user = user(username);
        Cheque cheque = ocrSource.loadCompleted(chequeId).cheque(); // 409 OCR_NOT_COMPLETED otherwise: the standard workflow comes first and is untouched
        if (!busy.compareAndSet(false, true)) throw new ApiException(HttpStatus.CONFLICT, "ENHANCE_BUSY", "An enhancement run is already in progress. Please try again shortly.");
        running.add(chequeId);
        try {
            byte[] data = storage.read(cheque.getImagePath());
            if (!sha256(data).equals(cheque.getFileSha256())) throw new OcrClientException("STORED_FILE_INTEGRITY_FAILED");
            List<String> variants = props.effectiveVariants();
            boolean tess = props.tesseractEnabled();
            JsonNode n = validator.validate(client.enhance(data, variants, tess), cheque.getFileSha256()); // also proves the result belongs to this file
            byte[] bytes = n.toString().getBytes(StandardCharsets.UTF_8);
            String path = storage.store(bytes, "json"); // the full raw result, unmodified; the cheque image itself is never written
            OffsetDateTime done = OffsetDateTime.now();
            String meta = "{\"file\":\"%s\",\"sha256\":\"%s\",\"completedAt\":\"%s\",\"variants\":%s,\"tesseractInvoked\":%b,\"decision\":\"%s\",\"candidates\":%d,\"processingMs\":%d}".formatted(
                    path, sha256(bytes), done, mapper.writeValueAsString(variants), n.get("tesseract").path("invoked").asBoolean(false), n.get("payee").get("decision").asString(),
                    n.get("payee").get("candidates").size(), n.get("processingMs").asInt());
            AuditLog a = audit.save(new AuditLog("CHEQUE", chequeId, RUN, user.getId(), meta, ip));
            return new RunView(chequeId, "COMPLETED", a.getId(), done, null, n, NOTICE);
        } catch (OcrClientException e) {
            fail(chequeId, user.getId(), e.getCode(), ip);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "ENHANCE_FAILED", "The enhancement run could not be completed (" + e.getCode() + ").");
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("Enhancement failed for cheque {}: {}", chequeId, e.getClass().getSimpleName()); // class only, never content
            fail(chequeId, user.getId(), "ENHANCE_INTERNAL_ERROR", ip);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "ENHANCE_FAILED", "The enhancement run could not be completed.");
        } finally {
            running.remove(chequeId);
            busy.set(false);
        }
    }

    private void fail(UUID chequeId, UUID userId, String code, String ip) {
        try {
            audit.save(new AuditLog("CHEQUE", chequeId, FAILED, userId, "{\"errorCode\":\"%s\"}".formatted(code), ip));
        } catch (RuntimeException e) {
            log.error("Could not record the failed enhancement run for cheque {}: {}", chequeId, e.getClass().getSimpleName());
        }
    }

    @Transactional(readOnly = true)
    public RunView latest(UUID chequeId) {
        if (!props.enabled()) return empty(chequeId, "DISABLED");
        ocrSource.cheque(chequeId); // 404 for an unknown cheque
        if (running.contains(chequeId)) return empty(chequeId, "RUNNING");
        AuditLog a = audit.findFirstByEntityIdAndActionInOrderByCreatedAtDesc(chequeId, List.of(RUN, FAILED)).orElse(null);
        if (a == null) return empty(chequeId, "NOT_RUN");
        JsonNode meta = mapper.readTree(a.getNewValue());
        if (FAILED.equals(a.getAction())) return new RunView(chequeId, "FAILED", a.getId(), null, meta.get("errorCode").asString(), null, NOTICE);
        return new RunView(chequeId, "COMPLETED", a.getId(), OffsetDateTime.parse(meta.get("completedAt").asString()), null, load(meta), NOTICE);
    }

    /** Reads the stored result and proves it is the file that was audited (a changed file is refused). */
    private JsonNode load(JsonNode meta) {
        byte[] bytes = storage.read(meta.get("file").asString());
        if (!sha256(bytes).equals(meta.get("sha256").asString())) throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "ENHANCE_RECORD_INTEGRITY_FAILED", "The stored enhancement record does not match its audit hash.");
        return mapper.readTree(new String(bytes, StandardCharsets.UTF_8));
    }

    /**
     * The operator picks a candidate. The SERVER copies that candidate's text from the stored run (the client cannot supply a value) and saves it through the existing confirmation
     * workflow as a payee correction (same validation, versioning, conflict check and audit). Original OCR outputs are untouched. Only the latest run can be used.
     */
    @Transactional
    public FieldState selectPayee(UUID chequeId, SelectPayee req, String username, String ip) {
        requireEnabled();
        User user = user(username);
        if (req == null || req.runId() == null || req.rank() == null || req.expectedVersion() == null) throw invalid("A run, a candidate rank and expectedVersion are required.");
        AuditLog a = audit.findFirstByEntityIdAndActionInOrderByCreatedAtDesc(chequeId, List.of(RUN, FAILED)).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "ENHANCE_NOT_RUN", "No enhancement run exists for this cheque."));
        if (!a.getId().equals(req.runId()) || !RUN.equals(a.getAction())) throw new ApiException(HttpStatus.CONFLICT, "ENHANCE_RUN_STALE", "A newer enhancement run exists. Reload and try again.");
        JsonNode result = load(mapper.readTree(a.getNewValue()));
        JsonNode cand = null;
        for (JsonNode c : result.get("payee").get("candidates")) if (c.get("rank").asInt() == req.rank()) cand = c;
        if (cand == null) throw new ApiException(HttpStatus.CONFLICT, "ENHANCE_CANDIDATE_NOT_FOUND", "That candidate does not exist in this run.");
        FieldState state = confirmations.put(chequeId, ConfirmField.PAYEE_NAME, new ConfirmationRequest("CORRECT", cand.get("text").asString(), req.expectedVersion()), username, ip);
        audit.save(new AuditLog("CHEQUE", chequeId, SELECTED, user.getId(),
                "{\"runId\":\"%s\",\"rank\":%d,\"decision\":\"%s\",\"version\":%d}".formatted(a.getId(), req.rank(), result.get("payee").get("decision").asString(), state.current().version()), ip));
        return state;
    }

    private RunView empty(UUID chequeId, String status) { return new RunView(chequeId, status, null, null, null, null, NOTICE); }

    private void requireEnabled() {
        if (!props.enabled()) throw new ApiException(HttpStatus.CONFLICT, "ENHANCE_DISABLED", "The experimental OCR enhancement is not enabled.");
    }

    private User user(String username) {
        return users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).orElseThrow(() -> new InvalidCredentialsException("Unknown user."));
    }

    private static ApiException invalid(String msg) { return new ApiException(HttpStatus.BAD_REQUEST, "ENHANCE_REQUEST_INVALID", msg); }

    private static String sha256(byte[] data) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
