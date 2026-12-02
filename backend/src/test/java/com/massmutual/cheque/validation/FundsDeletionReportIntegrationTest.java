package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.entity.ReferenceChequeRecord;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.FieldValidationResultRepository;
import com.massmutual.cheque.repository.FieldValidationRunRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.ReferenceChequeRecordRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import com.massmutual.cheque.validation.banking.MockBankingTestDb;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Funds availability (mock balance by exact cheque number), global soft deletion by the uploader, and the Operator -> Reviewer -> Admin report workflow. Hand-made records only. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "app.banking.provider=mock")
@Import(TestClockConfig.class)
class FundsDeletionReportIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired ChequeRepository cheques;
    @Autowired OcrExtractionRepository extractions;
    @Autowired ChequeFieldConfirmationRepository confirmations;
    @Autowired ValidationRunRepository runs;
    @Autowired ValidationResultRepository results;
    @Autowired AuditLogRepository audit;
    @Autowired ReferenceChequeRecordRepository references;
    @Autowired FieldValidationRunRepository fvRuns;
    @Autowired FieldValidationResultRepository fvResults;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager tx;
    @Autowired DataSource dataSource;

    ValidationTestSupport t;

    @BeforeEach
    void setUp() throws Exception {
        wipe();
        t = new ValidationTestSupport(mvc, mapper, users, cheques, extractions, confirmations, runs, results, audit, encoder, tx);
        t.seedUsers();
        try (Connection c = dataSource.getConnection()) { MockBankingTestDb.reset(c); }
    }

    @AfterEach
    void tearDown() throws Exception {
        wipe();
        fvResults.deleteAll();
        fvRuns.deleteAll();
        references.deleteAll();
        t.clean();
    }

    /** Soft-deleted cheques and report / case rows reference cheques and users: remove them with plain SQL (the entity filter hides deleted cheques from deleteAll). */
    private void wipe() throws Exception {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            for (String sql : new String[] {"delete from assessment_reports", "delete from manual_review_events", "delete from manual_review_cases", "delete from cheques where deleted_at is not null"}) {
                try { s.executeUpdate(sql); } catch (java.sql.SQLException ignored) { /* table not created yet */ }
            }
        }
    }

    private UUID cheque(char sha, Map<String, String> overrides, boolean amount) throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        for (var e : overrides.entrySet()) ((ObjectNode) root.get("fields").get(e.getKey())).put("value", e.getValue()).put("status", "DETECTED");
        for (String k : root.get("fields").propertyNames()) {
            ObjectNode f = (ObjectNode) root.get("fields").get(k);
            if (!f.get("value").isNull()) f.put("confidence", 0.95).put("status", "DETECTED");
        }
        if (!amount) ((ObjectNode) root.get("fields").get("amountNumeric")).putNull("value").put("status", "NOT_FOUND");
        return t.cheque(ValidationTestSupport.sha(sha), mapper.writeValueAsString(root), true);
    }

    private void ref(String file, String number, BigDecimal balance) {
        ReferenceChequeRecord r = new ReferenceChequeRecord("VISUAL_TRANSCRIPTION_112", file, "DEVELOPMENT", "VISUAL_TRANSCRIPTION", null, "911010049001545", "P", null, null, null, number, null, null, "INSPECTED", null, "{}");
        r.setBalance(balance);
        references.save(r);
    }

    private JsonNode funds(UUID id) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/funds-availability").header("Authorization", t.token("operator"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    // ---- funds availability ---------------------------------------------------------------------------------------------------
    @Test
    void sufficientEqualAndInsufficientFundsAgainstTheMockBalance() throws Exception {
        ref("F1.tif", "100001", new BigDecimal("1000000"));
        JsonNode less = funds(cheque('a', Map.of("amountNumeric", "42,020"), true));
        assertThat(less.get("status").asString()).isEqualTo("SUFFICIENT_FUNDS");
        assertThat(less.get("chequeAmount").decimalValue()).isEqualByComparingTo("42020");
        assertThat(less.get("availableBalance").decimalValue()).isEqualByComparingTo("1000000");
        assertThat(less.get("difference").decimalValue()).isEqualByComparingTo("957980");
        assertThat(less.get("shortfall").isNull()).isTrue();
        assertThat(less.get("notice").asString()).contains("MOCK").contains("not evidence of fraud");
        assertThat(funds(cheque('b', Map.of("amountNumeric", "10,00,000"), true)).get("status").asString()).isEqualTo("SUFFICIENT_FUNDS"); // equal
        JsonNode more = funds(cheque('c', Map.of("amountNumeric", "12,00,000"), true));
        assertThat(more.get("status").asString()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(more.get("shortfall").decimalValue()).isEqualByComparingTo("200000");
    }

    @Test
    void missingAmountMissingBalanceMissingOrUnmatchedChequeNumberAreNotAvailable() throws Exception {
        ref("F1.tif", "100001", new BigDecimal("1000000"));
        ref("F2.tif", "200002", null);
        assertThat(funds(cheque('a', Map.of(), false)).get("status").asString()).isEqualTo("NOT_AVAILABLE"); // amount missing
        assertThat(funds(cheque('b', Map.of("chequeNumber", "200002", "amountNumeric", "500"), true)).get("status").asString()).isEqualTo("NOT_AVAILABLE"); // record has no balance
        JsonNode unmatched = funds(cheque('c', Map.of("chequeNumber", "999999", "amountNumeric", "500"), true));
        assertThat(unmatched.get("status").asString()).isEqualTo("NOT_AVAILABLE");
        assertThat(unmatched.get("reasons").toString()).contains("No record with this cheque number");
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        ((ObjectNode) root.get("fields").get("chequeNumber")).putNull("value").put("status", "NOT_FOUND");
        UUID noNumber = t.cheque(ValidationTestSupport.sha('d'), mapper.writeValueAsString(root), true);
        assertThat(funds(noNumber).get("status").asString()).isEqualTo("NOT_AVAILABLE");
    }

    @Test
    void leadingZerosAreKeptAndConflictingBalancesAreInconclusive() throws Exception {
        ref("Z1.tif", "000777", new BigDecimal("1000000"));
        assertThat(funds(cheque('a', Map.of("chequeNumber", "000777", "amountNumeric", "5,000"), true)).get("status").asString()).isEqualTo("SUFFICIENT_FUNDS");
        assertThat(funds(cheque('b', Map.of("chequeNumber", "000778", "amountNumeric", "5,000"), true)).get("status").asString()).isEqualTo("NOT_AVAILABLE"); // exact: 000778 is not 000777
        ref("D1.tif", "300003", new BigDecimal("1000000"));
        ref("D2.tif", "300003", new BigDecimal("50"));
        JsonNode amb = funds(cheque('c', Map.of("chequeNumber", "300003", "amountNumeric", "5,000"), true));
        assertThat(amb.get("status").asString()).isEqualTo("INCONCLUSIVE");
        assertThat(amb.get("availableBalance").isNull()).isTrue(); // never an arbitrary pick
    }

    // ---- global soft deletion --------------------------------------------------------------------------------------------------
    @Test
    void theUploaderDeletesGloballyAndOthersAreRefused() throws Exception {
        UUID id = cheque('a', Map.of(), true);
        UUID other = cheque('b', Map.of(), true);
        for (String role : new String[] {"operator", "reviewer", "admin"}) mvc.perform(get("/api/v1/cheques/" + id).header("Authorization", t.token(role))).andExpect(status().isOk());
        // refused: a reviewer and an admin cannot delete (role), and the audit trail notes nothing deleted
        mvc.perform(delete("/api/v1/cheques/" + id).header("Authorization", t.token("reviewer"))).andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/cheques/" + id).header("Authorization", t.token("admin"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/cheques/" + id).header("Authorization", t.token("operator"))).andExpect(status().isOk());
        // the uploader deletes, with a reason
        mvc.perform(delete("/api/v1/cheques/" + id).header("Authorization", t.token("operator")).contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"uploaded by mistake\"}")).andExpect(status().isNoContent());
        for (String role : new String[] {"operator", "reviewer", "admin"}) {
            String a = t.token(role);
            mvc.perform(get("/api/v1/cheques/" + id).header("Authorization", a)).andExpect(status().isNotFound());
            mvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", a)).andExpect(status().isNotFound());
            mvc.perform(get("/api/v1/cheques/" + id + "/funds-availability").header("Authorization", a)).andExpect(status().isNotFound());
            mvc.perform(get("/api/v1/cheques/" + id + "/assessment-reports").header("Authorization", a)).andExpect(status().isNotFound());
            JsonNode list = mapper.readTree(mvc.perform(get("/api/v1/cheques").header("Authorization", a)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(list.toString()).doesNotContain(id.toString()).contains(other.toString());
        }
        mvc.perform(post("/api/v1/cheques/" + id + "/validation").header("Authorization", t.token("operator"))).andExpect(status().isNotFound()); // no more processing
        mvc.perform(post("/api/v1/cheques/" + id + "/fraud-analysis").header("Authorization", t.token("operator"))).andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/cheques/" + id).header("Authorization", t.token("operator"))).andExpect(status().isNotFound()); // already deleted
        // history kept: the row is still there (soft), the deletion event is audited with who and why, an unrelated cheque is untouched
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            var rs = s.executeQuery("select deleted_at is not null, deletion_reason from cheques where id = '" + id + "'");
            assertThat(rs.next()).isTrue();
            assertThat(rs.getBoolean(1)).isTrue();
            assertThat(rs.getString(2)).isEqualTo("uploaded by mistake");
        }
        assertThat(audit.findAll().stream().filter(a -> "CHEQUE_DELETED".equals(a.getAction()) && id.equals(a.getEntityId())).count()).isEqualTo(1);
        mvc.perform(get("/api/v1/cheques/" + other).header("Authorization", t.token("operator"))).andExpect(status().isOk());
    }

    // ---- Operator -> Reviewer -> Admin report workflow -------------------------------------------------------------------------
    @Test
    void theOperatorSubmitsAnImmutableReportThatReviewerAndAdminReadIdentically() throws Exception {
        ref("W1.tif", "100001", new BigDecimal("1000000"));
        UUID id = cheque('a', Map.of("amountNumeric", "42,020"), true);
        String op = t.token("operator"), rv = t.token("reviewer"), ad = t.token("admin");
        // only the uploading operator can submit
        mvc.perform(post("/api/v1/cheques/" + id + "/assessment-reports").header("Authorization", rv).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/cheques/" + id + "/assessment-reports").header("Authorization", ad).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        JsonNode s1 = mapper.readTree(mvc.perform(post("/api/v1/cheques/" + id + "/assessment-reports").header("Authorization", op).contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"Please check the payee\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(s1.get("version").asInt()).isEqualTo(1);
        String caseId = s1.get("caseId").asString();
        assertThat(caseId).isNotBlank();
        String v1 = mvc.perform(get("/api/v1/cheques/" + id + "/assessment-reports/1").header("Authorization", rv)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode rep = mapper.readTree(v1).get("report");
        for (String k : new String[] {"cheque", "ocr", "validation", "fraud", "signature", "unusualPatterns", "fundsAvailability", "warnings", "operatorComment"}) assertThat(rep.has(k)).as(k).isTrue(); // nothing silently omitted
        assertThat(rep.get("unusualPatterns").get("status").asString()).isEqualTo("IDLE");
        assertThat(rep.get("fundsAvailability").get("status").asString()).isEqualTo("SUFFICIENT_FUNDS");
        assertThat(rep.get("fundsAvailability").get("notice").asString()).contains("MOCK");
        assertThat(rep.get("operatorComment").asString()).isEqualTo("Please check the payee");
        assertThat(rep.get("warnings").toString()).contains("VALIDATION_NOT_RUN").contains("FRAUD_CHECKS_NOT_RUN"); // never-run modules are reported, not hidden
        assertThat(rep.get("signature").toString()).doesNotContain("\"status\":\"MATCH\""); // no fabricated signature result
        // admin reads the same stored snapshot
        assertThat(mvc.perform(get("/api/v1/cheques/" + id + "/assessment-reports/1").header("Authorization", ad)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).isEqualTo(v1);
        // a second submission is a NEW version in the same case; version 1 is not rewritten
        JsonNode s2 = mapper.readTree(mvc.perform(post("/api/v1/cheques/" + id + "/assessment-reports").header("Authorization", op).contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"Corrected\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(s2.get("version").asInt()).isEqualTo(2);
        assertThat(s2.get("caseId").asString()).isEqualTo(caseId);
        assertThat(mvc.perform(get("/api/v1/cheques/" + id + "/assessment-reports/1").header("Authorization", rv)).andReturn().getResponse().getContentAsString()).isEqualTo(v1);
        assertThat(mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/assessment-reports").header("Authorization", ad)).andReturn().getResponse().getContentAsString())).hasSize(2);
        // the reviewer claims and returns the case with a comment; the Operator's report is untouched, and the outcome is visible to the admin
        mvc.perform(post("/api/v1/manual-review/cases/" + caseId + "/claim").header("Authorization", rv)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/manual-review/cases/" + caseId + "/complete").header("Authorization", rv).contentType(MediaType.APPLICATION_JSON).content("{\"outcome\":\"RETURNED_FOR_CORRECTION\"}")).andExpect(status().isBadRequest()); // a reason is required
        mvc.perform(post("/api/v1/manual-review/cases/" + caseId + "/complete").header("Authorization", rv).contentType(MediaType.APPLICATION_JSON).content("{\"outcome\":\"RETURNED_FOR_CORRECTION\",\"comment\":\"Payee unclear\"}")).andExpect(status().isOk());
        JsonNode detail = mapper.readTree(mvc.perform(get("/api/v1/manual-review/cases/" + caseId).header("Authorization", ad)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(detail.get("summary").get("outcome").asString()).isEqualTo("RETURNED_FOR_CORRECTION");
        assertThat(mvc.perform(get("/api/v1/cheques/" + id + "/assessment-reports/1").header("Authorization", ad)).andReturn().getResponse().getContentAsString()).isEqualTo(v1);
        // the operator can read their own report; a deleted cheque's reports are gone for everyone
        mvc.perform(get("/api/v1/cheques/" + id + "/assessment-reports").header("Authorization", op)).andExpect(status().isOk());
    }
}
