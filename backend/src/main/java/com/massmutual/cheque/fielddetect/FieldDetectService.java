package com.massmutual.cheque.fielddetect;

import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.exception.InvalidCredentialsException;
import com.massmutual.cheque.fielddetect.FieldDetectDtos.ClassState;
import com.massmutual.cheque.fielddetect.FieldDetectDtos.RunView;
import com.massmutual.cheque.fielddetect.FieldDetectDtos.Status;
import com.massmutual.cheque.ocr.OcrClientException;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.storage.FileStorageService;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * EXPERIMENTAL field localisation workflow. The detector LOCATES fields; it never reads text and never declares a field absent. A field with no detection is
 * NOT_DETECTED_NEEDS_REVIEW (which is NOT proof of absence). FIELD_ABSENT_CONFIRMED exists only when an authorised operator (OPERATOR role) confirms it, with an evidence note, for
 * a class the latest detection run did not find. The full result is stored UNMODIFIED as a file; the audit log holds its path, hash and counts, never values or notes.
 */
@Service
public class FieldDetectService {
    private static final Logger log = LoggerFactory.getLogger(FieldDetectService.class);
    static final String RUN = "FIELD_DETECTION_RUN", FAILED = "FIELD_DETECTION_FAILED";
    static final String NOTICE = "Experimental. The detector only locates fields; it does not read them. 'Not detected, needs review' is not proof that a field is absent: only an authorised operator can confirm absence.";

    private final FieldDetectProperties props;
    private final FieldDetectClient client;
    private final FieldDetectValidator validator;
    private final FieldAbsenceRepository absences;
    private final ChequeRepository cheques;
    private final FileStorageService storage;
    private final AuditLogRepository audit;
    private final UserRepository users;
    private final ObjectMapper mapper;
    private final AtomicBoolean busy = new AtomicBoolean(false);

    public FieldDetectService(FieldDetectProperties props, FieldDetectClient client, FieldDetectValidator validator, FieldAbsenceRepository absences, ChequeRepository cheques,
            FileStorageService storage, AuditLogRepository audit, UserRepository users, ObjectMapper mapper) {
        this.props = props; this.client = client; this.validator = validator; this.absences = absences; this.cheques = cheques; this.storage = storage; this.audit = audit; this.users = users; this.mapper = mapper;
    }

    public Status status() { return new Status(props.enabled(), FieldDetectValidator.CLASSES, "Experimental, default off; locates fields only."); }

    public RunView run(UUID chequeId, String username, String ip) {
        requireEnabled();
        User user = user(username);
        Cheque cheque = cheques.findById(chequeId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Cheque not found."));
        if (!busy.compareAndSet(false, true)) throw new ApiException(HttpStatus.CONFLICT, "FIELD_DETECT_BUSY", "A detection run is already in progress.");
        try {
            byte[] data = storage.read(cheque.getImagePath());
            if (!sha256(data).equals(cheque.getFileSha256())) throw new OcrClientException("STORED_FILE_INTEGRITY_FAILED");
            JsonNode n = validator.validate(client.detect(data), cheque.getFileSha256());
            byte[] bytes = n.toString().getBytes(StandardCharsets.UTF_8);
            String path = storage.store(bytes, "json");
            OffsetDateTime done = OffsetDateTime.now();
            String meta = "{\"file\":\"%s\",\"sha256\":\"%s\",\"completedAt\":\"%s\",\"detections\":%d,\"model\":\"%s\"}".formatted(path, sha256(bytes), done, n.get("detections").size(), n.get("model").get("name").asString().replaceAll("[^A-Za-z0-9._-]", ""));
            AuditLog a = audit.save(new AuditLog("CHEQUE", chequeId, RUN, user.getId(), meta, ip));
            return view(chequeId, a.getId(), done, n);
        } catch (OcrClientException e) {
            fail(chequeId, user.getId(), e.getCode(), ip);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "FIELD_DETECT_FAILED", "The field detection could not be completed (" + e.getCode() + ").");
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("Field detection failed for cheque {}: {}", chequeId, e.getClass().getSimpleName());
            fail(chequeId, user.getId(), "FIELD_DETECT_INTERNAL_ERROR", ip);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FIELD_DETECT_FAILED", "The field detection could not be completed.");
        } finally {
            busy.set(false);
        }
    }

    private void fail(UUID chequeId, UUID userId, String code, String ip) {
        try { audit.save(new AuditLog("CHEQUE", chequeId, FAILED, userId, "{\"errorCode\":\"%s\"}".formatted(code), ip)); } catch (RuntimeException e) { log.error("could not record the failure: {}", e.getClass().getSimpleName()); }
    }

    @Transactional(readOnly = true)
    public RunView latest(UUID chequeId) {
        if (!props.enabled()) return new RunView(chequeId, "DISABLED", null, null, null, null, List.of(), NOTICE);
        cheques.findById(chequeId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Cheque not found."));
        AuditLog a = audit.findFirstByEntityIdAndActionInOrderByCreatedAtDesc(chequeId, List.of(RUN, FAILED)).orElse(null);
        if (a == null) return new RunView(chequeId, "NOT_RUN", null, null, null, null, List.of(), NOTICE);
        JsonNode meta = mapper.readTree(a.getNewValue());
        if (FAILED.equals(a.getAction())) return new RunView(chequeId, "FAILED", a.getId(), null, meta.get("errorCode").asString(), null, List.of(), NOTICE);
        byte[] bytes = storage.read(meta.get("file").asString());
        if (!sha256(bytes).equals(meta.get("sha256").asString())) throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FIELD_DETECT_RECORD_INTEGRITY_FAILED", "The stored detection record does not match its audit hash.");
        return view(chequeId, a.getId(), OffsetDateTime.parse(meta.get("completedAt").asString()), mapper.readTree(new String(bytes, StandardCharsets.UTF_8)));
    }

    private RunView view(UUID chequeId, UUID runId, OffsetDateTime at, JsonNode result) {
        Map<String, FieldAbsenceConfirmation> abs = new HashMap<>();
        absences.findByChequeIdAndRevokedAtIsNull(chequeId).forEach(c -> abs.put(c.getFieldClass(), c));
        List<ClassState> states = new ArrayList<>();
        for (String c : FieldDetectValidator.CLASSES) {
            int cnt = 0; double best = 0;
            for (JsonNode d : result.get("detections")) if (c.equals(d.get("class").asString())) { cnt++; best = Math.max(best, d.get("score").asDouble()); }
            FieldAbsenceConfirmation ab = abs.get(c);
            String state = cnt > 0 ? "DETECTED" : ab != null ? "FIELD_ABSENT_CONFIRMED" : "NOT_DETECTED_NEEDS_REVIEW";
            states.add(new ClassState(c, state, cnt, cnt > 0 ? best : null, ab == null ? null : users.findById(ab.getConfirmedBy()).map(User::getUsername).orElse("unknown"), ab == null ? null : ab.getConfirmedAt(),
                    ab == null ? null : ab.getEvidenceNote(), cnt > 0 && ab != null));
        }
        return new RunView(chequeId, "COMPLETED", runId, at, null, result, states, NOTICE);
    }

    /** Operator-only: confirm that a field the latest run did not find is genuinely absent. A detector can never do this. */
    @Transactional
    public RunView confirmAbsence(UUID chequeId, String field, String note, String username, String ip) {
        requireEnabled();
        User user = user(username);
        if (user.getRole() != Role.OPERATOR) throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Only an authorised operator can confirm that a field is absent.");
        if (field == null || !FieldDetectValidator.CLASSES.contains(field)) throw new ApiException(HttpStatus.BAD_REQUEST, "FIELD_INVALID", "Unknown field class.");
        if (note == null || note.strip().length() < 5 || note.length() > 500) throw new ApiException(HttpStatus.BAD_REQUEST, "EVIDENCE_NOTE_REQUIRED", "An evidence note of 5 to 500 characters is required (do not write personal data).");
        RunView latest = latest(chequeId);
        if (!"COMPLETED".equals(latest.status())) throw new ApiException(HttpStatus.CONFLICT, "NO_DETECTION_RUN", "A completed detection run is required first.");
        ClassState st = latest.states().stream().filter(s -> s.fieldClass().equals(field)).findFirst().orElseThrow();
        if ("DETECTED".equals(st.state())) throw new ApiException(HttpStatus.CONFLICT, "FIELD_WAS_DETECTED", "The detector found this field, so its absence cannot be confirmed.");
        if (absences.findByChequeIdAndFieldClassAndRevokedAtIsNull(chequeId, field).isPresent()) throw new ApiException(HttpStatus.CONFLICT, "ABSENCE_ALREADY_CONFIRMED", "Absence is already confirmed for this field.");
        absences.save(new FieldAbsenceConfirmation(chequeId, field, latest.runId(), user.getId(), note.strip()));
        audit.save(new AuditLog("CHEQUE", chequeId, "FIELD_ABSENCE_CONFIRMED", user.getId(), "{\"field\":\"%s\",\"detectionRun\":\"%s\"}".formatted(field, latest.runId()), ip)); // the note is stored in its own row, not in the audit log
        return latest(chequeId);
    }

    @Transactional
    public RunView revokeAbsence(UUID chequeId, String field, String username, String ip) {
        requireEnabled();
        User user = user(username);
        if (user.getRole() != Role.OPERATOR) throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Only an authorised operator can revoke an absence confirmation.");
        FieldAbsenceConfirmation c = absences.findByChequeIdAndFieldClassAndRevokedAtIsNull(chequeId, field).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "NO_ACTIVE_ABSENCE", "No active absence confirmation for this field."));
        c.revoke(user.getId());
        absences.save(c);
        audit.save(new AuditLog("CHEQUE", chequeId, "FIELD_ABSENCE_REVOKED", user.getId(), "{\"field\":\"%s\"}".formatted(field), ip));
        return latest(chequeId);
    }

    private void requireEnabled() { if (!props.enabled()) throw new ApiException(HttpStatus.CONFLICT, "FIELD_DETECT_DISABLED", "The experimental field detection is not enabled."); }

    private User user(String username) { return users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).orElseThrow(() -> new InvalidCredentialsException("Unknown user.")); }

    private static String sha256(byte[] data) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data)); } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
