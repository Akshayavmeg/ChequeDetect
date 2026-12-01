package com.massmutual.cheque.fraud;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.entity.OcrExtraction;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.entity.ValidationResultRow;
import com.massmutual.cheque.entity.ValidationRun;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Helpers for the fraud integration tests. Cheque rows carry invented values only; no image bytes are ever analysed (the AI service is scripted). */
final class FraudTestSupport {
    final MockMvc mvc;
    final ObjectMapper mapper;
    final UserRepository users;
    final ChequeRepository cheques;
    final OcrExtractionRepository extractions;
    final ChequeFieldConfirmationRepository confirmations;
    final ValidationRunRepository m5Runs;
    final ValidationResultRepository m5Results;
    final FraudRunRepository fraudRuns;
    final FraudModuleResultRepository fraudModules;
    final FraudFindingRepository fraudFindings;
    final AuditLogRepository audit;
    final PasswordEncoder encoder;
    final PlatformTransactionManager tx;
    final Path storageRoot;
    final List<Path> files = new ArrayList<>();

    FraudTestSupport(MockMvc mvc, ObjectMapper mapper, UserRepository users, ChequeRepository cheques, OcrExtractionRepository extractions,
            ChequeFieldConfirmationRepository confirmations, ValidationRunRepository m5Runs, ValidationResultRepository m5Results, FraudRunRepository fraudRuns,
            FraudModuleResultRepository fraudModules, FraudFindingRepository fraudFindings, AuditLogRepository audit, PasswordEncoder encoder, PlatformTransactionManager tx, Path storageRoot) {
        this.storageRoot = storageRoot;
        this.mvc = mvc;
        this.mapper = mapper;
        this.users = users;
        this.cheques = cheques;
        this.extractions = extractions;
        this.confirmations = confirmations;
        this.m5Runs = m5Runs;
        this.m5Results = m5Results;
        this.fraudRuns = fraudRuns;
        this.fraudModules = fraudModules;
        this.fraudFindings = fraudFindings;
        this.audit = audit;
        this.encoder = encoder;
        this.tx = tx;
    }

    void clean() {
        for (Path f : files) {
            try { Files.deleteIfExists(f); } catch (java.io.IOException ignored) { /* test cleanup */ }
        }
        files.clear();
        fraudFindings.deleteAll();
        fraudModules.deleteAll();
        fraudRuns.deleteAll();
        m5Results.deleteAll();
        m5Runs.deleteAll();
        confirmations.deleteAll();
        extractions.deleteAll();
        cheques.deleteAll();
        audit.deleteAll();
        users.deleteAll();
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

    private Map<String, Object> field(String value, Double conf, String verification) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("value", value);
        m.put("confidence", value == null ? null : conf);
        m.put("status", value == null ? "NOT_FOUND" : "DETECTED");
        m.put("verification", verification);
        return m;
    }

    /** A stored OCR response: invented field values, one box, an OCR confidence. */
    String ocrPayload() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("chequeNumber", field("100001", 0.97, "EVALUATED_RULE"));
        fields.put("bankName", field("AXIS BANK", null, "PROXY_CONSISTENCY"));
        fields.put("ifsc", field("UTIB0MOCK01", 0.98, "EVALUATED_RULE"));
        fields.put("accountNumber", field("999900000001", 0.8, "UNVERIFIED_HEURISTIC"));
        fields.put("payeeName", field("Test Payee Alpha", 0.8, "UNVERIFIED_HEURISTIC"));
        fields.put("amountNumeric", field(null, null, "UNVERIFIED_HEURISTIC"));
        fields.put("amountWords", field(null, null, "UNVERIFIED_HEURISTIC"));
        fields.put("chequeDate", field("2026-11-20", 0.8, "UNVERIFIED_HEURISTIC"));
        Map<String, Object> top = new LinkedHashMap<>();
        top.put("engineUsed", "paddleocr-ppocrv5-mobile-standard");
        top.put("fields", fields);
        top.put("ocrConfidence", 0.91);
        top.put("regions", List.of(Map.of("page", 1, "text", "invented text", "confidence", 0.9, "bbox", List.of(10, 10, 100, 40))));
        top.put("manualReview", Map.of("recommended", false, "reasons", List.of()));
        return mapper.writeValueAsString(top);
    }

    UUID cheque(String sha, boolean ocrCompleted) {
        User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.demo", "operator.demo").orElseThrow();
        String path = "fraud-test/" + UUID.randomUUID() + ".png";
        Cheque c = cheques.saveAndFlush(new Cheque(u, path, "scan.png", "image/png", 10, sha));
        try { // a few generic bytes at the stored path: the AI service is scripted in these tests, so nothing ever analyses them
            Path f = storageRoot.resolve(path);
            Files.createDirectories(f.getParent());
            Files.write(f, new byte[] {1, 2, 3});
            files.add(f);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        if (ocrCompleted) {
            new TransactionTemplate(tx).executeWithoutResult(s -> {
                cheques.claimForOcr(c.getId(), OffsetDateTime.now(), OffsetDateTime.now().minusMinutes(5));
                cheques.finishOcr(c.getId(), "OCR_COMPLETED");
                OcrExtraction e = new OcrExtraction(c.getId());
                e.succeed("paddleocr-ppocrv5-mobile-standard", ocrPayload(), false);
                extractions.save(e);
            });
        }
        return c.getId();
    }

    /** A completed M5 run for the cheque (what M6 reads). duplicateRefs: ids of cheques matched by the file hash (may be empty). */
    UUID m5Run(UUID chequeId, String accountRef, List<UUID> duplicateRefs) {
        User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.demo", "operator.demo").orElseThrow();
        ValidationRun run = new ValidationRun(chequeId, 1, "m5.final", u.getId());
        run.complete("NEEDS_REVIEW", false, true, "MOCK", "IN-DEFAULT-3M", "DEVELOPMENT_ASSUMPTION", OffsetDateTime.now(), "{}", accountRef,
                accountRef == null ? null : "100001", accountRef == null ? null : "UTIB", accountRef != null);
        m5Runs.saveAndFlush(run);
        StringBuilder refs = new StringBuilder("[");
        for (UUID d : duplicateRefs) {
            if (refs.length() > 1) refs.append(',');
            refs.append("{\"type\":\"CHEQUE\",\"id\":\"").append(d).append("\",\"matchedOn\":\"FILE_SHA256\"}");
        }
        refs.append(']');
        m5Results.save(new ValidationResultRow(run.getId(), "DUPLICATE", duplicateRefs.isEmpty() ? "PASS" : "FAIL", duplicateRefs.isEmpty() ? "INFO" : "WARNING", !duplicateRefs.isEmpty(),
                duplicateRefs.isEmpty() ? "[]" : "[\"DUPLICATE_FILE_SHA256\"]", "[]", null, refs.toString(), "{}"));
        return run.getId();
    }

    void confirm(UUID chequeId, String field, String value) {
        User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.demo", "operator.demo").orElseThrow();
        confirmations.saveAndFlush(new ChequeFieldConfirmation(chequeId, field, 1, null, null, null, null, null, "CORRECTED", value, u.getId()));
    }

    static String sha(char c) { return String.valueOf(c).repeat(64); }
}
