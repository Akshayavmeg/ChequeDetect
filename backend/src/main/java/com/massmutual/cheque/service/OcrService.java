package com.massmutual.cheque.service;

import com.massmutual.cheque.config.AiServiceProperties;
import com.massmutual.cheque.dto.OcrResultResponse;
import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.OcrExtraction;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.exception.InvalidCredentialsException;
import com.massmutual.cheque.exception.NotFoundException;
import com.massmutual.cheque.ocr.OcrClient;
import com.massmutual.cheque.ocr.OcrClientException;
import com.massmutual.cheque.ocr.OcrResponseValidator;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.storage.FileStorageService;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * M4: runs OCR for an uploaded cheque by sending its stored bytes to the internal AI service and saving the validated
 * extraction. Extraction only: no business validation, fraud analysis or approve/reject decision happens here.
 * Never logs file contents, OCR text or field values - only ids, status codes and exception class names.
 */
@Service
public class OcrService {

    private static final Logger log = LoggerFactory.getLogger(OcrService.class);
    private static final Set<String> TRANSIENT = Set.of("AI_SERVICE_UNAVAILABLE", "AI_SERVICE_TIMEOUT", "AI_SERVICE_ERROR", "OCR_BUSY", "OCR_INTERNAL_ERROR");

    private final ChequeRepository cheques;
    private final OcrExtractionRepository extractions;
    private final AuditLogRepository audit;
    private final UserRepository users;
    private final FileStorageService storage;
    private final OcrClient client;
    private final OcrResponseValidator validator;
    private final ObjectMapper mapper;
    private final AiServiceProperties props;
    private final ThreadPoolExecutor executor;
    private final TransactionTemplate tx;

    public OcrService(
            ChequeRepository cheques,
            OcrExtractionRepository extractions,
            AuditLogRepository audit,
            UserRepository users,
            FileStorageService storage,
            OcrClient client,
            OcrResponseValidator validator,
            ObjectMapper mapper,
            AiServiceProperties props,
            ThreadPoolExecutor ocrExecutor,
            PlatformTransactionManager txManager) {
        this.cheques = cheques;
        this.extractions = extractions;
        this.audit = audit;
        this.users = users;
        this.storage = storage;
        this.client = client;
        this.validator = validator;
        this.mapper = mapper;
        this.props = props;
        this.executor = ocrExecutor;
        this.tx = new TransactionTemplate(txManager);
    }

    /** Claims the cheque (atomic) and queues the job. Returns immediately; poll {@link #result}. */
    public void start(UUID chequeId, String username, String ip) {
        User user = users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).orElseThrow(() -> new InvalidCredentialsException("Unknown user."));
        if (!cheques.existsById(chequeId)) throw new NotFoundException("Cheque not found.");
        OffsetDateTime now = OffsetDateTime.now();
        Integer claimed = tx.execute(s -> {
            int n = cheques.claimForOcr(chequeId, now, now.minusSeconds(props.staleAfterSeconds()));
            if (n == 1) audit.save(new AuditLog("CHEQUE", chequeId, "OCR_STARTED", user.getId(), null, ip));
            return n;
        });
        if (claimed == null || claimed == 0) {
            String status = cheques.findById(chequeId).map(Cheque::getStatus).orElse("");
            if (status.equals("OCR_COMPLETED")) throw new ApiException(HttpStatus.CONFLICT, "OCR_ALREADY_COMPLETED", "OCR has already been completed for this cheque.");
            throw new ApiException(HttpStatus.CONFLICT, "OCR_IN_PROGRESS", "OCR is already running for this cheque.");
        }
        try {
            executor.execute(() -> process(chequeId, user.getId()));
        } catch (RejectedExecutionException e) {
            fail(chequeId, user.getId(), "OCR_BUSY");
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "OCR_BUSY", "OCR is busy. Please try again shortly.");
        }
    }

    void process(UUID chequeId, UUID userId) {
        try {
            Cheque cheque = cheques.findById(chequeId).orElseThrow(() -> new NotFoundException("Cheque not found."));
            byte[] data = storage.read(cheque.getImagePath());
            if (!sha256(data).equals(cheque.getFileSha256())) throw new OcrClientException("STORED_FILE_INTEGRITY_FAILED");
            String json = client.extract(data);
            JsonNode n = validator.validate(json, cheque.getFileSha256()); // also proves the result belongs to this file
            String engine = n.get("engineUsed").asString();
            boolean review = n.get("manualReview").get("recommended").asBoolean();
            tx.executeWithoutResult(s -> {
                if (cheques.finishOcr(chequeId, "OCR_COMPLETED") == 0) return; // this run lost its claim (stale takeover): drop the result
                OcrExtraction e = extractions.findByChequeId(chequeId).orElseGet(() -> new OcrExtraction(chequeId));
                e.succeed(engine, json, review);
                extractions.save(e);
                audit.save(new AuditLog("CHEQUE", chequeId, "OCR_COMPLETED", userId, "{\"manualReviewRecommended\":%b}".formatted(review), null));
            });
        } catch (OcrClientException e) {
            fail(chequeId, userId, e.getCode());
        } catch (RuntimeException e) {
            log.error("OCR processing failed for cheque {}: {}", chequeId, e.getClass().getSimpleName()); // class only, never content
            fail(chequeId, userId, "OCR_INTERNAL_ERROR");
        }
    }

    private void fail(UUID chequeId, UUID userId, String code) {
        try {
            tx.executeWithoutResult(s -> {
                if (cheques.finishOcr(chequeId, "OCR_FAILED") == 0) return;
                OcrExtraction e = extractions.findByChequeId(chequeId).orElseGet(() -> new OcrExtraction(chequeId));
                e.fail(code);
                extractions.save(e);
                audit.save(new AuditLog("CHEQUE", chequeId, "OCR_FAILED", userId, "{\"errorCode\":\"%s\"}".formatted(code), null));
            });
            log.warn("OCR failed for cheque {} code={}", chequeId, code);
        } catch (RuntimeException e) {
            log.error("Could not record OCR failure for cheque {}: {}", chequeId, e.getClass().getSimpleName());
        }
    }

    public OcrResultResponse result(UUID chequeId) {
        Cheque c = cheques.findById(chequeId).orElseThrow(() -> new NotFoundException("Cheque not found."));
        OcrExtraction e = extractions.findByChequeId(chequeId).orElse(null);
        String status = c.getStatus();
        boolean done = status.equals("OCR_COMPLETED") && e != null && e.getPayload() != null;
        boolean stale = status.equals("OCR_PROCESSING") && (c.getOcrStartedAt() == null || c.getOcrStartedAt().isBefore(OffsetDateTime.now().minusSeconds(props.staleAfterSeconds())));
        String code = status.equals("OCR_FAILED") && e != null ? e.getErrorCode() : null;
        boolean retryable = (status.equals("OCR_FAILED") && code != null && TRANSIENT.contains(code)) || stale;
        return new OcrResultResponse(
                chequeId, status, code, retryable, e == null ? null : e.getProcessedAt(),
                done ? e.getManualReviewRecommended() : null, done ? mapper.readTree(e.getPayload()) : null);
    }

    private static String sha256(byte[] data) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
