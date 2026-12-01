package com.massmutual.cheque.validation;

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
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import java.time.OffsetDateTime;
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

/** Shared helpers for the validation integration tests. All values are invented; no cheque images are created. */
final class ValidationTestSupport {
    final MockMvc mvc;
    final ObjectMapper mapper;
    final UserRepository users;
    final ChequeRepository cheques;
    final OcrExtractionRepository extractions;
    final ChequeFieldConfirmationRepository confirmations;
    final ValidationRunRepository runs;
    final ValidationResultRepository results;
    final AuditLogRepository audit;
    final PasswordEncoder encoder;
    final PlatformTransactionManager tx;

    ValidationTestSupport(MockMvc mvc, ObjectMapper mapper, UserRepository users, ChequeRepository cheques, OcrExtractionRepository extractions,
            ChequeFieldConfirmationRepository confirmations, ValidationRunRepository runs, ValidationResultRepository results, AuditLogRepository audit,
            PasswordEncoder encoder, PlatformTransactionManager tx) {
        this.mvc = mvc;
        this.mapper = mapper;
        this.users = users;
        this.cheques = cheques;
        this.extractions = extractions;
        this.confirmations = confirmations;
        this.runs = runs;
        this.results = results;
        this.audit = audit;
        this.encoder = encoder;
        this.tx = tx;
    }

    void clean() {
        results.deleteAll();
        runs.deleteAll();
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

    /** What the validated AI response looks like once stored. Null value = the field was not found. */
    static Map<String, Object> field(String value, Double conf, String verification) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("value", value);
        m.put("confidence", value == null ? null : conf);
        m.put("status", value == null ? "NOT_FOUND" : "DETECTED");
        m.put("verification", verification);
        return m;
    }

    String payload(String number, Double numConf, String bank, String ifsc, Double ifscConf, String account, String payee, String date, List<String> reasons) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("chequeNumber", field(number, numConf, "EVALUATED_RULE"));
        Map<String, Object> b = field(bank, null, "PROXY_CONSISTENCY");
        if (bank == null) b.put("status", "UNSUPPORTED");
        fields.put("bankName", b);
        fields.put("ifsc", field(ifsc, ifscConf, "EVALUATED_RULE"));
        fields.put("accountNumber", field(account, 0.80, "UNVERIFIED_HEURISTIC"));
        fields.put("payeeName", field(payee, 0.80, "UNVERIFIED_HEURISTIC"));
        fields.put("amountNumeric", field(null, null, "UNVERIFIED_HEURISTIC"));
        fields.put("amountWords", field(null, null, "UNVERIFIED_HEURISTIC"));
        fields.put("chequeDate", field(date, 0.80, "UNVERIFIED_HEURISTIC"));
        Map<String, Object> top = new LinkedHashMap<>();
        top.put("engineUsed", "paddleocr-ppocrv5-mobile-standard");
        top.put("fields", fields);
        top.put("manualReview", Map.of("recommended", !reasons.isEmpty(), "reasons", reasons));
        return mapper.writeValueAsString(top);
    }

    String goodPayload() {
        return payload("100001", 0.97, "AXIS BANK", "UTIB0MOCK01", 0.98, "999900000001", "Test Payee Alpha", "2026-11-20", List.of());
    }

    /** A cheque row with a completed (or not) OCR extraction, created directly (no upload, no image bytes needed by validation). */
    UUID cheque(String sha, String payloadJson, boolean ocrCompleted) {
        User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.demo", "operator.demo").orElseThrow();
        Cheque c = cheques.saveAndFlush(new Cheque(u, "test/" + UUID.randomUUID() + ".png", "scan.png", "image/png", 10, sha));
        if (ocrCompleted) {
            new TransactionTemplate(tx).executeWithoutResult(s -> {
                cheques.claimForOcr(c.getId(), OffsetDateTime.now(), OffsetDateTime.now().minusMinutes(5));
                cheques.finishOcr(c.getId(), "OCR_COMPLETED");
                OcrExtraction e = new OcrExtraction(c.getId());
                e.succeed("paddleocr-ppocrv5-mobile-standard", payloadJson, false);
                extractions.save(e);
            });
        }
        return c.getId();
    }

    static String sha(char c) { return String.valueOf(c).repeat(64); }
}
