package com.massmutual.cheque.enhance;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.OcrExtraction;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.storage.FileStorageService;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Helpers for the enhancement tests. Every value is invented and generic; the stored "image" is a few plain bytes, never a cheque image. The OCR service is faked: no inference runs. */
final class EnhanceTestSupport {
    static final byte[] BYTES = "plain test bytes, not an image".getBytes(StandardCharsets.UTF_8);
    static final String SHA = sha(BYTES);

    /** Scripted stand-in for the enhancement service; records what it was asked. */
    static class FakeClient implements EnhanceClient {
        volatile Function<byte[], String> behaviour;
        final AtomicInteger calls = new AtomicInteger();
        volatile List<String> lastVariants;
        volatile boolean lastTesseract;

        @Override
        public String enhance(byte[] file, List<String> variants, boolean tesseract) {
            calls.incrementAndGet(); lastVariants = variants; lastTesseract = tesseract;
            return behaviour.apply(file);
        }
    }

    final MockMvc mvc; final ObjectMapper mapper; final UserRepository users; final ChequeRepository cheques; final OcrExtractionRepository extractions;
    final ChequeFieldConfirmationRepository confirmations; final AuditLogRepository audit; final PasswordEncoder encoder; final PlatformTransactionManager tx; final FileStorageService storage;

    EnhanceTestSupport(MockMvc mvc, ObjectMapper mapper, UserRepository users, ChequeRepository cheques, OcrExtractionRepository extractions, ChequeFieldConfirmationRepository confirmations,
            AuditLogRepository audit, PasswordEncoder encoder, PlatformTransactionManager tx, FileStorageService storage) {
        this.mvc = mvc; this.mapper = mapper; this.users = users; this.cheques = cheques; this.extractions = extractions; this.confirmations = confirmations; this.audit = audit;
        this.encoder = encoder; this.tx = tx; this.storage = storage;
    }

    void clean() { confirmations.deleteAll(); extractions.deleteAll(); cheques.deleteAll(); audit.deleteAll(); users.deleteAll(); }

    void seedUsers() {
        clean();
        for (Role r : Role.values()) {
            String n = r.name().toLowerCase() + ".demo";
            users.save(new User(n, n + "@massmutual.test", encoder.encode("Massmutual@123"), r));
        }
    }

    String token(String role) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + role + ".demo@massmutual.test\",\"password\":\"Massmutual@123\"}")).andReturn().getResponse().getContentAsString();
        return "Bearer " + mapper.readTree(body).get("accessToken").asString();
    }

    UUID cheque(boolean ocrCompleted) {
        User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.demo", "operator.demo").orElseThrow();
        Cheque c = cheques.saveAndFlush(new Cheque(u, storage.store(BYTES, "bin"), "scan.png", "image/png", BYTES.length, SHA));
        if (ocrCompleted) {
            new TransactionTemplate(tx).executeWithoutResult(s -> {
                cheques.claimForOcr(c.getId(), OffsetDateTime.now(), OffsetDateTime.now().minusMinutes(5));
                cheques.finishOcr(c.getId(), "OCR_COMPLETED");
                OcrExtraction e = new OcrExtraction(c.getId());
                e.succeed("paddleocr-ppocrv5-mobile-standard", production(), false);
                extractions.save(e);
            });
        }
        return c.getId();
    }

    String production() {
        Map<String, Object> f = new LinkedHashMap<>();
        for (String k : List.of("chequeNumber", "bankName", "ifsc", "accountNumber", "amountNumeric", "amountWords", "chequeDate")) f.put(k, field(null, null));
        f.put("payeeName", field("Production Payee", 0.8));
        return json(Map.of("engineUsed", "paddleocr-ppocrv5-mobile-standard", "fields", f, "manualReview", Map.of("recommended", false, "reasons", List.of())));
    }

    static Map<String, Object> field(String v, Double conf) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("value", v); m.put("confidence", v == null ? null : conf); m.put("status", v == null ? "NOT_FOUND" : "DETECTED"); m.put("verification", "UNVERIFIED_HEURISTIC");
        return m;
    }

    static Map<String, Object> candidate(int rank, String text, double score) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("rank", rank); c.put("text", text); c.put("rankingScore", score); c.put("penalty", 0.0); c.put("penalties", List.of()); c.put("factors", Map.of("anchorRelation", 1.0));
        c.put("factorsNotAssessed", List.of()); c.put("reasons", List.of("anchor relation 1.00")); c.put("independentSupports", 2); c.put("bbox", List.of(1, 2, 30, 40));
        c.put("supports", List.of(Map.of("model", "v5", "variant", "original", "text", text, "modelConfidence", 0.9, "bbox", List.of(1, 2, 30, 40), "polygons", List.of()),
                Map.of("model", "v6", "variant", "original", "text", text, "modelConfidence", 0.7, "bbox", List.of(1, 2, 30, 40), "polygons", List.of())));
        return c;
    }

    /** A valid service response for the stored file: two ranked candidates ("Candidate One" is rank 1). */
    Map<String, Object> response(String sha, String decision) {
        Map<String, Object> payee = new LinkedHashMap<>();
        payee.put("decision", decision); payee.put("reasons", decision.equals("RANKED") ? List.of() : List.of("AMBIGUOUS_TOP_CANDIDATES"));
        payee.put("candidates", List.of(candidate(1, "Candidate One", 0.81), candidate(2, "Candidate Two", 0.55)));
        payee.put("thresholds", Map.of("minScore", 0.5)); payee.put("scoring", Map.of("note", "not a probability")); payee.put("anchors", Map.of("state", "BOTH_ANCHORS")); payee.put("excludedLines", List.of());
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("architecture", "ENHANCEMENT_V1"); r.put("imageSha256", sha); r.put("pageCount", 1); r.put("processedPage", 1); r.put("imageSize", Map.of("width", 600, "height", 200));
        r.put("generatedAt", "2026-11-30T10:00:00Z"); r.put("options", Map.of("variants", List.of("original"), "tesseract", false));
        r.put("variants", List.of(Map.of("name", "original", "used", true))); r.put("sources", List.of(Map.of("variant", "original", "model", "v5", "lineCount", 0, "lines", List.of())));
        r.put("paddleFields", Map.of()); r.put("tesseract", Map.of("engine", "tesseract", "invoked", false, "reasons", Map.of(), "skipped", "DISABLED_BY_REQUEST"));
        r.put("payee", payee); r.put("models", Map.of()); r.put("processingMs", 12);
        return r;
    }

    String json(Object o) { return mapper.writeValueAsString(o); }

    static String sha(byte[] data) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
