package com.massmutual.cheque.dualocr;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.OcrExtraction;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.ocr.OcrClientException;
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

/** Helpers for the Dual-OCR tests. Every value is invented and generic; the stored "image" is a few plain bytes, never a cheque image. The OCR service is faked: no inference runs. */
final class DualOcrTestSupport {
    static final byte[] BYTES = "plain test bytes, not an image".getBytes(StandardCharsets.UTF_8);
    static final String SHA = sha(BYTES);

    /** Scripted stand-in for the experimental service. */
    static class FakeClient implements DualOcrClient {
        volatile Function<byte[], String> behaviour;
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public String extract(byte[] file) {
            calls.incrementAndGet();
            return behaviour.apply(file);
        }
    }

    final MockMvc mvc; final ObjectMapper mapper; final UserRepository users; final ChequeRepository cheques; final OcrExtractionRepository extractions;
    final ChequeFieldConfirmationRepository confirmations; final AuditLogRepository audit; final PasswordEncoder encoder; final PlatformTransactionManager tx;
    final FileStorageService storage; final DualOcrRunRepository runs; final DualOcrResultRepository results; final DualOcrSelectionRepository selections;

    DualOcrTestSupport(MockMvc mvc, ObjectMapper mapper, UserRepository users, ChequeRepository cheques, OcrExtractionRepository extractions, ChequeFieldConfirmationRepository confirmations,
            AuditLogRepository audit, PasswordEncoder encoder, PlatformTransactionManager tx, FileStorageService storage, DualOcrRunRepository runs, DualOcrResultRepository results,
            DualOcrSelectionRepository selections) {
        this.mvc = mvc; this.mapper = mapper; this.users = users; this.cheques = cheques; this.extractions = extractions; this.confirmations = confirmations; this.audit = audit;
        this.encoder = encoder; this.tx = tx; this.storage = storage; this.runs = runs; this.results = results; this.selections = selections;
    }

    void clean() {
        selections.deleteAll(); results.deleteAll(); runs.deleteAll(); confirmations.deleteAll(); extractions.deleteAll(); cheques.deleteAll(); audit.deleteAll(); users.deleteAll();
    }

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

    /** A cheque whose stored file is BYTES, with a completed production OCR record (the standard workflow) that the experiment must never alter. */
    UUID cheque(boolean ocrCompleted) {
        User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.demo", "operator.demo").orElseThrow();
        String path = storage.store(BYTES, "bin");
        Cheque c = cheques.saveAndFlush(new Cheque(u, path, "scan.png", "image/png", BYTES.length, SHA));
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
        return json(Map.of("engineUsed", "paddleocr-ppocrv5-mobile-standard", "fields", fields("Production Payee", 0.80, "999900000001", "1500.00", "2026-11-20"),
                "manualReview", Map.of("recommended", false, "reasons", List.of())));
    }

    static Map<String, Object> field(String v, Double conf, String verification) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("value", v); m.put("confidence", v == null ? null : conf); m.put("status", v == null ? "NOT_FOUND" : "DETECTED"); m.put("verification", verification);
        return m;
    }

    static Map<String, Object> fields(String payee, double conf, String account, String amount, String date) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("chequeNumber", field("123456", 0.97, "EVALUATED_RULE"));
        Map<String, Object> bank = field("AXIS BANK", null, "PROXY_CONSISTENCY");
        f.put("bankName", bank);
        f.put("ifsc", field("UTIB0001234", 0.98, "EVALUATED_RULE"));
        f.put("accountNumber", field(account, conf, "UNVERIFIED_HEURISTIC"));
        f.put("payeeName", field(payee, conf, "UNVERIFIED_HEURISTIC"));
        f.put("amountNumeric", field(amount, conf, "UNVERIFIED_HEURISTIC"));
        f.put("amountWords", field(null, null, "UNVERIFIED_HEURISTIC"));
        f.put("chequeDate", field(date, conf, "UNVERIFIED_HEURISTIC"));
        return f;
    }

    Map<String, Object> extraction(String sha, String engine, Map<String, Object> fields, List<List<Integer>> bboxes) {
        Map<String, Object> x = new LinkedHashMap<>();
        x.put("engineUsed", engine); x.put("imageSha256", sha); x.put("pageCount", 1); x.put("selectedPage", 1); x.put("fields", fields); x.put("ocrConfidence", 0.9);
        x.put("regions", bboxes.stream().map(b -> Map.of("page", 1, "text", "sample", "confidence", 0.9, "bbox", b)).toList());
        x.put("manualReview", Map.of("recommended", false, "reasons", List.of())); x.put("processingMs", 5);
        return x;
    }

    static Map<String, Object> model(String rec, char h) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("recogniser", rec); m.put("recogniserSha256", String.valueOf(h).repeat(64)); m.put("detector", "PP-OCRv5_mobile_det"); m.put("detectorSha256", "d".repeat(64)); m.put("paddleocrVersion", "3.7.0");
        m.put("note", rec.contains("v6") ? "upstream commit abc" : null);
        return m;
    }

    static final List<List<Integer>> BOXES = List.of(List.of(1, 2, 30, 40), List.of(5, 60, 90, 80));

    /** A valid service response: baseline reads "Baseline Payee" (conf 0.60), candidate reads "Candidate Payee" (conf 0.95: higher confidence must NOT matter). */
    Map<String, Object> response(String sha) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("architecture", "SHARED_V5_DETECTION");
        r.put("baseline", extraction(sha, "ppocrv5-mobile-rec-shared-detection", fields("Baseline Payee", 0.60, "999900000001", "1500.00", "2026-11-20"), BOXES));
        r.put("candidate", extraction(sha, "ppocrv6-small-rec-shared-detection", fields("Candidate Payee", 0.95, "999900000002", null, "2026-11-21"), BOXES));
        r.put("sharedDetection", Map.of("detector", "PP-OCRv5_mobile_det", "params", Map.of("thresh", 0.3), "pages", List.of(Map.of("page", 1, "polygons", List.of())), "detectionMs", 3));
        r.put("models", Map.of("baseline", model("PP-OCRv5_mobile_rec", 'a'), "candidate", model("PP-OCRv6_small_rec", 'c')));
        r.put("processingMs", 12);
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

    static OcrClientException fail(String code) { return new OcrClientException(code); }
}
