package com.massmutual.cheque.validation;

import tools.jackson.databind.node.ObjectNode;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import com.massmutual.cheque.validation.banking.MockBankingTestDb;
import java.math.BigDecimal;
import java.sql.Connection;
import java.util.List;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Cross-record comparison (read-only): exact/mismatch/partial/not-available per field against the mock banking reference data, with provenance. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "app.banking.provider=mock")
@Import(TestClockConfig.class)
class FieldComparisonIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired ChequeRepository cheques;
    @Autowired OcrExtractionRepository extractions;
    @Autowired ChequeFieldConfirmationRepository confirmations;
    @Autowired ValidationRunRepository runs;
    @Autowired ValidationResultRepository results;
    @Autowired AuditLogRepository audit;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager tx;
    @Autowired DataSource dataSource;

    ValidationTestSupport t;

    @BeforeEach
    void setUp() throws Exception {
        t = new ValidationTestSupport(mvc, mapper, users, cheques, extractions, confirmations, runs, results, audit, encoder, tx);
        t.seedUsers();
        try (Connection c = dataSource.getConnection()) { MockBankingTestDb.reset(c); }
    }

    @AfterEach
    void tearDown() { t.clean(); }

    /** goodPayload with the given overrides on top (null value = leave the standard reading). */
    private UUID cheque(char sha, Map<String, String> overrides) throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        for (var e : overrides.entrySet()) {
            ObjectNode f = (ObjectNode) root.get("fields").get(e.getKey());
            f.put("value", e.getValue()).put("confidence", 0.9).put("status", "DETECTED");
        }
        // these tests exercise the comparison rules, so the standard readings are made reliable (>= the configured 0.90); low-confidence behaviour has its own test
        for (String k : root.get("fields").propertyNames()) {
            ObjectNode f = (ObjectNode) root.get("fields").get(k);
            if (!f.get("value").isNull() && f.get("confidence").asDouble() < 0.9) f.put("confidence", 0.95);
        }
        return t.cheque(ValidationTestSupport.sha(sha), mapper.writeValueAsString(root), true);
    }

    private JsonNode compare(UUID id, String role) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/field-comparison").header("Authorization", t.token(role))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static JsonNode row(JsonNode c, String field) {
        for (JsonNode r : c.get("rows")) if (r.get("field").asString().equals(field)) return r;
        throw new AssertionError("no row " + field);
    }

    private static String res(JsonNode c, String field) { return row(c, field).get("result").asString(); }

    @Test
    void aCleanChequeMatchesEveryFieldThatHasAReference() throws Exception {
        UUID id = cheque('a', Map.of("amountNumeric", "1500.50", "amountWords", "One thousand five hundred rupees and fifty paise only"));
        JsonNode c = compare(id, "operator");
        assertThat(res(c, "Account number")).isEqualTo("MATCH");
        assertThat(res(c, "Cheque number")).isEqualTo("MATCH");
        assertThat(res(c, "IFSC code")).isEqualTo("MATCH");
        assertThat(res(c, "Bank name")).isEqualTo("MATCH");
        assertThat(res(c, "Payee name")).isEqualTo("MATCH");
        assertThat(res(c, "Cheque date")).isEqualTo("MATCH");
        assertThat(row(c, "Account number").get("extractedBasis").asString()).startsWith("OCR reading"); // never presented as verified
        assertThat(row(c, "Account number").get("reference").asString()).endsWith("0001").startsWith("*");
        assertThat(row(c, "Account number").get("referenceSource").asString()).contains("MOCK");
        // no amount reference exists: never compared with anything but the cheque's own words
        assertThat(res(c, "Amount in figures")).isEqualTo("MATCH"); // a well-formed amount (format check only: no reference amount exists)
        assertThat(row(c, "Amount in figures").get("explanation").asString()).contains("no authorized reference amount");
        assertThat(res(c, "Figures versus words")).isEqualTo("MATCH");
    }

    @Test
    void accountMismatchIsReportedAndNothingElseIsGuessed() throws Exception {
        JsonNode c = compare(cheque('b', Map.of("accountNumber", "999900000099")), "reviewer");
        assertThat(res(c, "Account number")).isEqualTo("NOT_AVAILABLE"); // absent from the FICTIONAL mock list: says nothing about a real account
        assertThat(res(c, "Cheque number")).isEqualTo("NOT_AVAILABLE"); // no account record, so no issued series to compare with
        assertThat(row(c, "Account number").get("explanation").asString()).contains("fictional").contains("no authorized banking reference");
    }

    @Test
    void ifscAndBankComparison() throws Exception {
        JsonNode sameBank = compare(cheque('c', Map.of("ifsc", "UTIB0MOCK02")), "operator");
        assertThat(res(sameBank, "IFSC code")).isEqualTo("PARTIAL_MATCH"); // same bank code, other branch
        JsonNode other = compare(cheque('d', Map.of("ifsc", "ICIC0MOCK01")), "operator");
        assertThat(res(other, "IFSC code")).isEqualTo("MISMATCH");
        JsonNode bank = compare(cheque('e', Map.of("bankName", "CANARA BANK")), "operator"); // account is Axis
        assertThat(res(bank, "Bank name")).isEqualTo("MISMATCH");
        assertThat(row(bank, "Bank name").get("reference").asString()).isEqualTo("AXIS BANK");
    }

    @Test
    void chequeNumberOutsideTheIssuedSeriesOrInACancelledOneIsAMismatch() throws Exception {
        assertThat(res(compare(cheque('f', Map.of("chequeNumber", "100055")), "operator"), "Cheque number")).isEqualTo("MISMATCH"); // cancelled book
        assertThat(res(compare(cheque('g', Map.of("chequeNumber", "555555")), "operator"), "Cheque number")).isEqualTo("MISMATCH"); // not issued
    }

    @Test
    void amountWordsAreComparedWithTheFiguresOnTheSameCheque() throws Exception {
        assertThat(res(compare(cheque('h', Map.of("amountNumeric", "1500.00", "amountWords", "One thousand five hundred only")), "operator"), "Figures versus words")).isEqualTo("MATCH");
        JsonNode bad = compare(cheque('i', Map.of("amountNumeric", "1500.00", "amountWords", "Two thousand only")), "operator");
        assertThat(res(bad, "Figures versus words")).isEqualTo("MISMATCH");
        assertThat(row(bad, "Figures versus words").get("explanation").asString()).contains("nothing is reconciled");
        assertThat(row(bad, "Amount in words").get("extracted").asString()).isEqualTo("Two thousand only"); // original wording preserved
        assertThat(res(compare(cheque('j', Map.of("amountNumeric", "250000", "amountWords", "Two lakh fifty thousand only")), "operator"), "Figures versus words")).isEqualTo("MATCH");
        JsonNode gib = compare(cheque('k', Map.of("amountNumeric", "1500", "amountWords", "gibberish text")), "operator");
        assertThat(res(gib, "Amount in words")).isEqualTo("INCONCLUSIVE");
        assertThat(res(gib, "Figures versus words")).isEqualTo("INCONCLUSIVE");
    }

    @Test
    void missingReferenceDataIsNotAvailableAndAMissingReadingIsInconclusive() throws Exception {
        JsonNode c = compare(t.cheque(ValidationTestSupport.sha('l'), t.payload("100001", 0.97, "AXIS BANK", "UTIB0MOCK01", 0.98, null, "Test Payee Alpha", "2026-11-20", java.util.List.of()), true), "operator");
        assertThat(res(c, "Account number")).isEqualTo("INCONCLUSIVE");
        assertThat(res(c, "Amount in figures")).isEqualTo("INCONCLUSIVE");
        assertThat(res(c, "Amount in words")).isEqualTo("NOT_AVAILABLE");
        assertThat(res(c, "Figures versus words")).isEqualTo("NOT_ASSESSED");
    }

    @Test
    void confirmedValuesTakePrecedenceAndTheOriginalOcrIsUnchanged() throws Exception {
        UUID id = cheque('m', Map.of("accountNumber", "999900000099")); // OCR read a wrong account
        assertThat(res(compare(id, "operator"), "Account number")).isEqualTo("NOT_AVAILABLE");
        mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/ACCOUNT_NUMBER").header("Authorization", t.token("operator")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"CORRECT\",\"value\":\"999900000001\",\"expectedVersion\":0}")).andExpect(status().isOk());
        JsonNode c = compare(id, "operator");
        assertThat(res(c, "Account number")).isEqualTo("MATCH");
        assertThat(row(c, "Account number").get("extractedBasis").asString()).isEqualTo("operator-corrected");
        assertThat(res(c, "Cheque number")).isEqualTo("MATCH"); // now resolvable
        String ocr = extractions.findByChequeId(id).orElseThrow().getPayload();
        assertThat(mapper.readTree(ocr).get("fields").get("accountNumber").get("value").asString()).isEqualTo("999900000099"); // original OCR untouched
    }

    @Test
    void expectedPayeeIsTheReferenceWhenSet_andComparingWritesNothing() throws Exception {
        UUID id = cheque('n', Map.of());
        long before = audit.count() + confirmations.count() + runs.count();
        JsonNode c = compare(id, "operator");
        assertThat(row(c, "Payee name").get("referenceSource").asString()).contains("matched account"); // permitted payees, no expected payee set
        mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/EXPECTED_PAYEE").header("Authorization", t.token("operator")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"CORRECT\",\"value\":\"Someone Entirely Else\",\"expectedVersion\":0}")).andExpect(status().isOk());
        JsonNode d = compare(id, "operator");
        assertThat(row(d, "Payee name").get("referenceSource").asString()).contains("Expected payee");
        assertThat(res(d, "Payee name")).isEqualTo("MISMATCH");
        long mid = audit.count() + confirmations.count() + runs.count();
        compare(id, "reviewer"); compare(id, "admin");
        assertThat(audit.count() + confirmations.count() + runs.count()).isEqualTo(mid); // reading comparisons changes nothing
        assertThat(mid).isGreaterThan(before);
    }
}
