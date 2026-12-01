package com.massmutual.cheque.decision;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.entity.ValidationResultRow;
import com.massmutual.cheque.entity.ValidationRun;
import com.massmutual.cheque.fraud.FraudAnalysisRun;
import com.massmutual.cheque.fraud.FraudFindingRepository;
import com.massmutual.cheque.fraud.FraudModuleResultRepository;
import com.massmutual.cheque.fraud.FraudModuleResultRow;
import com.massmutual.cheque.fraud.FraudRunRepository;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** Seeds stored M5/M6 rows with invented codes only. No image, OCR text or cheque value is ever created or read. */
final class DecisionTestSupport {
    final MockMvc mvc; final ObjectMapper mapper; final UserRepository users; final ChequeRepository cheques; final ChequeFieldConfirmationRepository confirmations;
    final ValidationRunRepository m5Runs; final ValidationResultRepository m5Results; final FraudRunRepository fraudRuns; final FraudModuleResultRepository fraudModules;
    final FraudFindingRepository fraudFindings; final DecisionRunRepository decisions; final AuditLogRepository audit; final OcrExtractionRepository extractions; final PasswordEncoder encoder;

    DecisionTestSupport(MockMvc mvc, ObjectMapper mapper, UserRepository users, ChequeRepository cheques, ChequeFieldConfirmationRepository confirmations, ValidationRunRepository m5Runs,
            ValidationResultRepository m5Results, FraudRunRepository fraudRuns, FraudModuleResultRepository fraudModules, FraudFindingRepository fraudFindings,
            DecisionRunRepository decisions, AuditLogRepository audit, OcrExtractionRepository extractions, PasswordEncoder encoder) {
        this.mvc = mvc; this.mapper = mapper; this.users = users; this.cheques = cheques; this.confirmations = confirmations; this.m5Runs = m5Runs; this.m5Results = m5Results;
        this.fraudRuns = fraudRuns; this.fraudModules = fraudModules; this.fraudFindings = fraudFindings; this.decisions = decisions; this.audit = audit; this.extractions = extractions; this.encoder = encoder;
    }

    void clean() {
        decisions.deleteAll(); fraudFindings.deleteAll(); fraudModules.deleteAll(); fraudRuns.deleteAll(); m5Results.deleteAll(); m5Runs.deleteAll();
        confirmations.deleteAll(); extractions.deleteAll(); cheques.deleteAll(); audit.deleteAll(); users.deleteAll();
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

    UUID cheque() {
        User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.demo", "operator.demo").orElseThrow();
        return cheques.saveAndFlush(new Cheque(u, "decision-test/" + UUID.randomUUID() + ".png", "scan.png", "image/png", 10, "d".repeat(64))).getId();
    }

    /** A completed M5 run. ocrAt is null in these tests (the cheque has no OCR row), which matches the current OCR timestamp. */
    UUID m5(UUID chequeId, boolean critical) {
        User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.demo", "operator.demo").orElseThrow();
        ValidationRun run = new ValidationRun(chequeId, 1, "m5.final", u.getId());
        run.complete(critical ? "HAS_CRITICAL_FAILURE" : "ALL_PASSED", critical, false, "NONE", "IN-DEFAULT-3M", "DEVELOPMENT_ASSUMPTION", null, "{}", null, null, null, false);
        m5Runs.saveAndFlush(run);
        for (String rule : List.of("CHEQUE_SERIES", "ACCOUNT_STATUS", "CHEQUE_DATE", "PAYEE_MATCH", "DUPLICATE", "IFSC_BANK")) {
            boolean fail = critical && rule.equals("ACCOUNT_STATUS");
            m5Results.save(new ValidationResultRow(run.getId(), rule, fail ? "FAIL" : "PASS", fail ? "CRITICAL" : "INFO", fail, fail ? "[\"ACCOUNT_CLOSED\"]" : "[]", "[]", null, "[]", "{}"));
        }
        return run.getId();
    }

    /** A completed fraud run against the given M5 run; statuses per module in TAMPERING, DUPLICATE, SIGNATURE, PATTERNS, ANOMALY order. */
    UUID fraud(UUID chequeId, UUID m5RunId, String band, String... statuses) {
        FraudAnalysisRun run = new FraudAnalysisRun(chequeId, 1, null, "m6.1", "x");
        run.complete(band, "[]", "[]", "{}", null, m5RunId);
        fraudRuns.saveAndFlush(run);
        String[] names = {"TAMPERING", "DUPLICATE", "SIGNATURE", "PATTERNS", "ANOMALY"};
        for (int i = 0; i < names.length; i++) fraudModules.save(new FraudModuleResultRow(run.getId(), names[i], statuses[i], "COMPLETED".equals(statuses[i]) ? null : "MODULE_DISABLED", 1, "t", "[]", "{}"));
        return run.getId();
    }

    void confirm(UUID chequeId, String field) {
        User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.demo", "operator.demo").orElseThrow();
        confirmations.saveAndFlush(new ChequeFieldConfirmation(chequeId, field, 1, null, null, null, null, null, "CORRECTED", "TEST VALUE", u.getId()));
    }

    static OffsetDateTime now() { return OffsetDateTime.now(); }
}
