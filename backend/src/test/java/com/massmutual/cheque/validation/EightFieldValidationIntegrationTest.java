package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import java.sql.Connection;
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

/**
 * The eight-field validation workflow end to end (HTTP -> engine -> persistence): every field's match / mismatch / unavailable behaviour, the
 * provenance of historical references, operator-over-OCR precedence, role protection and idempotent, append-only history.
 * Clock is fixed at 2026-11-28. No sealed-test data is used: reference records here are tiny hand-made rows.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "app.banking.provider=mock")
@Import(TestClockConfig.class)
class EightFieldValidationIntegrationTest {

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
        t = new ValidationTestSupport(mvc, mapper, users, cheques, extractions, confirmations, runs, results, audit, encoder, tx);
        t.seedUsers();
        try (Connection c = dataSource.getConnection()) { MockBankingTestDb.reset(c); }
    }

    @AfterEach
    void tearDown() {
        fvResults.deleteAll();
        fvRuns.deleteAll();
        references.deleteAll();
        t.clean();
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------
    /** Standard reliable cheque (account, number, IFSC, bank, payee, date) with the given OCR overrides. confidence 0.95 unless {@code reliable} is false. */
    private UUID cheque(char sha, Map<String, String> overrides, boolean reliable) throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        for (var e : overrides.entrySet()) {
            ObjectNode f = (ObjectNode) root.get("fields").get(e.getKey());
            f.put("value", e.getValue()).put("confidence", 0.95).put("status", "DETECTED");
        }
        if (reliable) for (String k : root.get("fields").propertyNames()) {
            ObjectNode f = (ObjectNode) root.get("fields").get(k);
            if (!f.get("value").isNull() && f.get("confidence").asDouble() < 0.9) f.put("confidence", 0.95);
        }
        return t.cheque(ValidationTestSupport.sha(sha), mapper.writeValueAsString(root), true);
    }

    private UUID cheque(char sha, Map<String, String> overrides) throws Exception { return cheque(sha, overrides, true); }

    private JsonNode body(org.springframework.test.web.servlet.ResultActions a) throws Exception {
        return mapper.readTree(a.andReturn().getResponse().getContentAsString());
    }

    private JsonNode run(UUID id) throws Exception {
        return body(mvc.perform(post("/api/v1/cheques/" + id + "/field-validation").header("Authorization", t.token("operator"))).andExpect(status().isOk()));
    }

    private void confirm(UUID id, String field, String value, int version) throws Exception {
        mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/" + field).header("Authorization", t.token("operator")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"CORRECT\",\"value\":\"" + value + "\",\"expectedVersion\":" + version + "}")).andExpect(status().isOk());
    }

    private static JsonNode row(JsonNode run, String code) {
        for (JsonNode r : run.get("rows")) if (r.get("code").asString().equals(code)) return r;
        throw new AssertionError("no row " + code);
    }

    private static String res(JsonNode run, String code) { return row(run, code).get("result").asString(); }

    private void historical(String file, String split, String account, String number, String ifsc, String payee, String figures, String date) {
        references.save(new ReferenceChequeRecord("TEST_SET", file, split, "VISUAL_TRANSCRIPTION", null, account, payee, figures, null, date, number, "Axis Bank Ltd", ifsc, "INSPECTED", null, "{}"));
    }

    // ---- 1-3 account holder ------------------------------------------------------------------------------------------------
    @Test
    void accountHolderExactMatchIgnoresCaseWhitespaceAndPunctuation() throws Exception {
        UUID id = cheque('a', Map.of());
        confirm(id, "ACCOUNT_HOLDER_NAME", "mock  Holder. one", 0);
        JsonNode r = run(id);
        assertThat(res(r, "ACCOUNT_HOLDER_NAME")).isEqualTo("MATCH");
        assertThat(row(r, "ACCOUNT_HOLDER_NAME").get("extractedBasis").asString()).isEqualTo("operator-entered");
        assertThat(row(r, "ACCOUNT_HOLDER_NAME").get("reference").asString()).isEqualTo("MOCK HOLDER ONE");
        assertThat(row(r, "ACCOUNT_HOLDER_NAME").get("explanation").asString()).contains("not proof of ownership");
    }

    @Test
    void accountHolderMismatchPartialAndNeverTheSameAsThePayee() throws Exception {
        UUID id = cheque('b', Map.of());
        confirm(id, "ACCOUNT_HOLDER_NAME", "Someone Entirely Else", 0);
        assertThat(res(run(id), "ACCOUNT_HOLDER_NAME")).isEqualTo("MISMATCH");
        confirm(id, "ACCOUNT_HOLDER_NAME", "Mock Holder Won", 1);
        JsonNode p = run(id);
        assertThat(res(p, "ACCOUNT_HOLDER_NAME")).isEqualTo("PARTIAL_MATCH"); // a spelling variation is never a confirmed match
        // nothing entered: the payee (Test Payee Alpha) is NOT used as the holder
        UUID none = cheque('c', Map.of());
        JsonNode n = run(none);
        assertThat(res(n, "ACCOUNT_HOLDER_NAME")).isEqualTo("NOT_AVAILABLE");
        assertThat(row(n, "ACCOUNT_HOLDER_NAME").get("extracted").isNull()).isTrue();
        assertThat(row(n, "ACCOUNT_HOLDER_NAME").get("explanation").asString()).contains("payee is never used");
    }

    // ---- 3 account number --------------------------------------------------------------------------------------------------
    @Test
    void accountNumberMatchMismatchAndStatus() throws Exception {
        assertThat(res(run(cheque('d', Map.of())), "ACCOUNT_NUMBER")).isEqualTo("MATCH");
        assertThat(res(run(cheque('e', Map.of("accountNumber", "999900000099"))), "ACCOUNT_NUMBER")).isEqualTo("NOT_AVAILABLE"); // not in the fictional mock list
        JsonNode closed = run(cheque('f', Map.of("accountNumber", "999900000005")));
        assertThat(res(closed, "ACCOUNT_NUMBER")).isEqualTo("PARTIAL_MATCH"); // exists, but the reference says CLOSED
        assertThat(row(closed, "ACCOUNT_NUMBER").get("explanation").asString()).contains("CLOSED");
        // harmless formatting only: spaces/hyphens are removed, digits are never guessed
        assertThat(res(run(cheque('g', Map.of("accountNumber", "9999 0000-0001"))), "ACCOUNT_NUMBER")).isEqualTo("MATCH");
    }

    // ---- 4-5 payee ---------------------------------------------------------------------------------------------------------
    @Test
    void payeeMatchMismatchMissingReferenceAndBearer() throws Exception {
        UUID id = cheque('h', Map.of());
        confirm(id, "EXPECTED_PAYEE", "TEST PAYEE ALPHA", 0);
        JsonNode ok = run(id);
        assertThat(res(ok, "PAYEE_NAME")).isEqualTo("MATCH");
        assertThat(row(ok, "PAYEE_NAME").get("referenceProvenance").asString()).isEqualTo("OPERATOR_CONFIRMED");
        confirm(id, "EXPECTED_PAYEE", "Another Person", 1);
        assertThat(res(run(id), "PAYEE_NAME")).isEqualTo("MISMATCH");
        JsonNode variation = run(cheque('i', Map.of("payeeName", "Test Payee Alfa")));
        assertThat(res(variation, "PAYEE_NAME")).isEqualTo("PARTIAL_MATCH"); // spelling variation: not silently a match
        JsonNode none = run(cheque('j', Map.of("accountNumber", "999900000099"))); // no matched account -> no permitted list, no expected payee
        assertThat(res(none, "PAYEE_NAME")).isEqualTo("NOT_AVAILABLE");
        assertThat(row(none, "PAYEE_NAME").get("explanation").asString()).contains("not used as an expectation");
        assertThat(res(run(cheque('k', Map.of("payeeName", "Bearer"))), "PAYEE_NAME")).isEqualTo("NOT_APPLICABLE");
    }

    // ---- 6-7 amounts -------------------------------------------------------------------------------------------------------
    @Test
    void figuresVersusWordsAndAmountDiscrepancies() throws Exception {
        JsonNode ok = run(cheque('l', Map.of("amountNumeric", "₹25,000", "amountWords", "Twenty Five Thousand")));
        assertThat(res(ok, "AMOUNT_FIGURES")).isEqualTo("MATCH");
        assertThat(row(ok, "AMOUNT_FIGURES").get("extracted").asString()).isEqualTo("₹25,000"); // original text preserved
        assertThat(res(ok, "AMOUNT_WORDS")).isEqualTo("MATCH");
        assertThat(res(ok, "FIGURES_VS_WORDS")).isEqualTo("MATCH");
        JsonNode bad = run(cheque('m', Map.of("amountNumeric", "₹25,000", "amountWords", "Thirty Five Thousand")));
        assertThat(res(bad, "FIGURES_VS_WORDS")).isEqualTo("MISMATCH");
        assertThat(row(bad, "AMOUNT_WORDS").get("extracted").asString()).isEqualTo("Thirty Five Thousand"); // never silently corrected
        assertThat(res(run(cheque('n', Map.of("amountNumeric", "2,50,000", "amountWords", "Two lakh fifty thousand only"))), "FIGURES_VS_WORDS")).isEqualTo("MATCH"); // Indian grouping + lakh
        assertThat(res(run(cheque('o', Map.of("amountNumeric", "25OOO", "amountWords", "Twenty Five Thousand"))), "AMOUNT_FIGURES")).isEqualTo("MISMATCH"); // malformed
        JsonNode amb = run(cheque('p', Map.of("amountNumeric", "12,3,4", "amountWords", "Twenty Five Thousand")));
        assertThat(res(amb, "AMOUNT_FIGURES")).isEqualTo("INCONCLUSIVE"); // ambiguous grouping is not guessed
        assertThat(res(amb, "FIGURES_VS_WORDS")).isEqualTo("INCONCLUSIVE");
        assertThat(res(run(cheque('q', Map.of("amountNumeric", "0", "amountWords", "Twenty"))), "AMOUNT_FIGURES")).isEqualTo("MISMATCH");
        assertThat(res(run(cheque('r', Map.of("amountWords", "Twenty Five Thousand"))), "FIGURES_VS_WORDS")).isEqualTo("NOT_ASSESSED"); // no figures
    }

    // ---- 8-9 dates ---------------------------------------------------------------------------------------------------------
    @Test
    void dateValidStaleFutureImpossibleAndAmbiguous() throws Exception {
        assertThat(res(run(cheque('s', Map.of("chequeDate", "2026-11-20"))), "CHEQUE_DATE")).isEqualTo("MATCH");
        JsonNode stale = run(cheque('t', Map.of("chequeDate", "2026-06-01")));
        assertThat(res(stale, "CHEQUE_DATE")).isEqualTo("MISMATCH");
        assertThat(row(stale, "CHEQUE_DATE").get("explanation").asString()).contains("stale-dated").contains("not a verified bank policy"); // policy is not presented as bank policy
        JsonNode future = run(cheque('u', Map.of("chequeDate", "2027-01-15")));
        assertThat(res(future, "CHEQUE_DATE")).isEqualTo("MISMATCH");
        assertThat(row(future, "CHEQUE_DATE").get("explanation").asString()).contains("post-dated");
        JsonNode impossible = run(cheque('v', Map.of("chequeDate", "2026-02-30")));
        assertThat(res(impossible, "CHEQUE_DATE")).isEqualTo("MISMATCH");
        assertThat(row(impossible, "CHEQUE_DATE").get("explanation").asString()).contains("not a real calendar date");
        assertThat(res(run(cheque('w', Map.of("chequeDate", "03/04/2026"))), "CHEQUE_DATE")).isEqualTo("INCONCLUSIVE"); // dd/mm vs mm/dd is not guessed
    }

    // ---- 10 duplicates, repeated submissions, historical references ---------------------------------------------------------
    @Test
    void duplicateChequeAgainstAnotherValidatedChequeInThisSystem() throws Exception {
        UUID first = cheque('x', Map.of());
        confirm(first, "ACCOUNT_NUMBER", "999900000001", 0);
        mvc.perform(post("/api/v1/cheques/" + first + "/validation").header("Authorization", t.token("operator"))).andExpect(status().isOk());
        JsonNode r = run(cheque('y', Map.of())); // same bank, account and cheque number
        assertThat(res(r, "DUPLICATE_CHEQUE")).isEqualTo("MISMATCH");
        assertThat(row(r, "DUPLICATE_CHEQUE").get("explanation").asString()).contains("not by itself proof of fraud");
        assertThat(res(r, "REPEATED_SUBMISSION")).isEqualTo("MATCH"); // different file
        // a cheque never matches itself; the twin has not been validated yet, so this system has no run to compare with
        assertThat(res(run(first), "DUPLICATE_CHEQUE")).isEqualTo("MATCH");
    }

    @Test
    void repeatedSubmissionOfTheIdenticalFile() throws Exception {
        cheque('z', Map.of());
        JsonNode again = run(cheque('z', Map.of())); // identical sha
        assertThat(res(again, "REPEATED_SUBMISSION")).isEqualTo("MISMATCH");
        assertThat(row(again, "REPEATED_SUBMISSION").get("explanation").asString()).contains("not by itself proof of fraud");
    }

    @Test
    void exactAndSimilarReferencesInTheHistoricalDatasetKeepTheirProvenance() throws Exception {
        historical("Hist A.tif", "DEVELOPMENT", "999900000001", "100001", "UTIB0MOCK01", "Some Payee", "10,000/-", "2025-01-10");
        JsonNode exact = run(cheque('1', Map.of("payeeName", "Some Payee", "amountNumeric", "10,000")));
        assertThat(res(exact, "DUPLICATE_CHEQUE")).isEqualTo("MISMATCH");
        assertThat(row(exact, "DUPLICATE_CHEQUE").get("explanation").asString()).contains("historical dataset").contains("VISUAL_TRANSCRIPTION");
        JsonNode h = row(exact, "HISTORICAL_REFERENCE");
        assertThat(h.get("referenceProvenance").asString()).isEqualTo("VISUAL_TRANSCRIPTION"); // never presented as bank-verified
        assertThat(h.get("referenceSource").asString()).contains("Hist A.tif").contains("DEVELOPMENT");
        assertThat(h.get("explanation").asString()).contains("not bank-verified").contains("never the expected value");
        assertThat(h.get("result").asString()).isEqualTo("PARTIAL_MATCH"); // payee & amount agree, the date differs (2026 vs 2025)
        assertThat(h.get("explanation").asString()).contains("Differ: cheque date");
        // a similar (one digit apart) reference is PARTIAL_MATCH, never an exact duplicate
        references.deleteAll();
        historical("Hist B.tif", "SEALED_TEST", "999900000001", "100002", "UTIB0MOCK01", null, null, null);
        JsonNode similar = run(cheque('2', Map.of()));
        assertThat(res(similar, "DUPLICATE_CHEQUE")).isEqualTo("PARTIAL_MATCH");
        assertThat(res(similar, "HISTORICAL_REFERENCE")).isEqualTo("NOT_AVAILABLE"); // no record for THIS number
        references.deleteAll();
        assertThat(res(run(cheque('3', Map.of())), "DUPLICATE_CHEQUE")).isEqualTo("MATCH"); // nothing similar anywhere
    }

    @Test
    void uncertainOrMissingHistoricalValuesAreNeverCompared() throws Exception {
        references.save(new ReferenceChequeRecord("TEST_SET", "Hist C.tif", "DEVELOPMENT", "VISUAL_TRANSCRIPTION", null, "999900000001", null, null, null, null, "100001", null, null, "INSPECTED",
                "UNCERTAIN: Payee Name", "{}")); // every other value was uncertain in the source -> null
        JsonNode h = row(run(cheque('4', Map.of())), "HISTORICAL_REFERENCE");
        assertThat(h.get("result").asString()).isEqualTo("INCONCLUSIVE");
        assertThat(h.get("explanation").asString()).contains("none of its values is usable");
    }

    // ---- 11-12 IFSC and bank -----------------------------------------------------------------------------------------------
    @Test
    void ifscFormatAndBankIfscConsistency() throws Exception {
        JsonNode badFormat = run(cheque('5', Map.of("ifsc", "UTIB1MOCK01")));
        assertThat(res(badFormat, "IFSC")).isEqualTo("MISMATCH");
        assertThat(row(badFormat, "IFSC").get("explanation").asString()).contains("11 characters");
        JsonNode good = run(cheque('6', Map.of()));
        assertThat(res(good, "IFSC")).isEqualTo("MATCH");
        assertThat(row(good, "IFSC").get("explanation").asString()).contains("does not prove that the account exists");
        assertThat(res(good, "BANK_NAME")).isEqualTo("MATCH");
        JsonNode conflict = run(cheque('7', Map.of("bankName", "CANARA BANK")));
        assertThat(res(conflict, "BANK_NAME")).isEqualTo("MISMATCH");
        assertThat(res(run(cheque('8', Map.of("ifsc", "ICIC0MOCK01"))), "IFSC")).isEqualTo("MISMATCH"); // another bank than the account's
    }

    // ---- 13-15 uncertainty, missing data, precedence -----------------------------------------------------------------------
    @Test
    void lowConfidenceOcrIsNeverEvidenceUntilTheOperatorConfirmsIt() throws Exception {
        UUID id = cheque('9', Map.of(), false); // standard fixture confidences are 0.80 (< 0.90)
        JsonNode r = run(id);
        assertThat(res(r, "ACCOUNT_NUMBER")).isEqualTo("INCONCLUSIVE");
        assertThat(row(r, "ACCOUNT_NUMBER").get("explanation").asString()).contains("low-confidence OCR reading").contains("would be MATCH");
        assertThat(row(r, "ACCOUNT_NUMBER").get("extractedBasis").asString()).contains("low confidence");
        confirm(id, "ACCOUNT_NUMBER", "999900000001", 0);
        JsonNode c = run(id);
        assertThat(res(c, "ACCOUNT_NUMBER")).isEqualTo("MATCH");
        assertThat(row(c, "ACCOUNT_NUMBER").get("extractedBasis").asString()).isEqualTo("operator-corrected");
        String ocr = extractions.findByChequeId(id).orElseThrow().getPayload();
        assertThat(mapper.readTree(ocr).get("fields").get("accountNumber").get("confidence").asDouble()).isEqualTo(0.80); // original OCR untouched
    }

    @Test
    void missingReferenceDataIsNeverAMismatch() throws Exception {
        JsonNode r = run(cheque('0', Map.of("accountNumber", "999900000099"))); // account unknown to the reference records
        assertThat(res(r, "ACCOUNT_NUMBER")).isEqualTo("NOT_AVAILABLE"); // absent from the fictional mock list: no authorized reference
        assertThat(res(r, "CHEQUE_NUMBER")).isEqualTo("NOT_AVAILABLE");
        assertThat(res(r, "ACCOUNT_HOLDER_NAME")).isEqualTo("NOT_AVAILABLE");
        assertThat(res(r, "HISTORICAL_REFERENCE")).isEqualTo("NOT_AVAILABLE");
    }

    // ---- 16-18 persistence, idempotence, access ----------------------------------------------------------------------------
    @Test
    void resultsPersistAreIdempotentAndAppendOnly() throws Exception {
        UUID id = cheque('A', Map.of());
        mvc.perform(get("/api/v1/cheques/" + id + "/field-validation").header("Authorization", t.token("operator"))).andExpect(status().isNoContent());
        JsonNode one = run(id);
        assertThat(one.get("runNumber").asInt()).isEqualTo(1);
        assertThat(one.get("rows")).hasSize(26);
        assertThat(one.get("summary").get("total").asInt()).isEqualTo(26);
        int counted = 0;
        for (String k : new String[] {"match", "mismatch", "partialMatch", "inconclusive", "unavailable"}) counted += one.get("summary").get(k).asInt();
        assertThat(counted).isEqualTo(26);
        JsonNode again = run(id);
        assertThat(again.get("reused").asBoolean()).isTrue(); // nothing changed -> no second run
        assertThat(again.get("runNumber").asInt()).isEqualTo(1);
        assertThat(fvRuns.findByChequeIdOrderByRunNumberDesc(id)).hasSize(1);
        confirm(id, "ACCOUNT_HOLDER_NAME", "Mock Holder One", 0); // a change -> a new run, the old one is kept
        JsonNode two = run(id);
        assertThat(two.get("runNumber").asInt()).isEqualTo(2);
        assertThat(fvRuns.findByChequeIdOrderByRunNumberDesc(id)).hasSize(2);
        JsonNode latest = body(mvc.perform(get("/api/v1/cheques/" + id + "/field-validation").header("Authorization", t.token("reviewer"))).andExpect(status().isOk()));
        assertThat(latest.get("runNumber").asInt()).isEqualTo(2);
        assertThat(res(latest, "ACCOUNT_HOLDER_NAME")).isEqualTo("MATCH");
        JsonNode hist = body(mvc.perform(get("/api/v1/cheques/" + id + "/field-validation/history").header("Authorization", t.token("reviewer"))).andExpect(status().isOk()));
        assertThat(hist).hasSize(2);
        assertThat(res(hist.get(1), "ACCOUNT_HOLDER_NAME")).isEqualTo("NOT_AVAILABLE"); // run 1 is preserved as it was
        assertThat(audit.findAll().stream().filter(a -> "FIELD_VALIDATION_RUN".equals(a.getAction())).count()).isEqualTo(2);
    }

    @Test
    void theM5ValidationRunAlsoStoresTheEightFieldResult() throws Exception {
        UUID id = cheque('B', Map.of());
        confirm(id, "ACCOUNT_NUMBER", "999900000001", 0);
        mvc.perform(post("/api/v1/cheques/" + id + "/validation").header("Authorization", t.token("operator"))).andExpect(status().isOk());
        assertThat(fvRuns.findByChequeIdOrderByRunNumberDesc(id)).hasSize(1); // one workflow, no second pipeline to trigger
    }

    @Test
    void onlyAnOperatorRunsItAndTheHistoryAndImportAreRoleProtected() throws Exception {
        UUID id = cheque('C', Map.of());
        for (String role : new String[] {"reviewer", "admin"})
            mvc.perform(post("/api/v1/cheques/" + id + "/field-validation").header("Authorization", t.token(role))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/cheques/" + id + "/field-validation")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/cheques/" + id + "/field-validation")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/cheques/" + id + "/field-validation/history").header("Authorization", t.token("operator"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/reference-data/visual-transcription/import").header("Authorization", t.token("operator"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/reference-data/visual-transcription/import").header("Authorization", t.token("reviewer"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/reference-data/visual-transcription/import").header("Authorization", t.token("admin"))).andExpect(status().isConflict()); // no workbook configured
        assertThat(fvRuns.count()).isZero(); // nothing was stored by the refused calls
    }

    @Test
    void runningItDecidesNothingAndChangesNoCheque() throws Exception {
        UUID id = cheque('D', Map.of());
        String statusBefore = cheques.findById(id).orElseThrow().getStatus();
        String ocrBefore = extractions.findByChequeId(id).orElseThrow().getPayload();
        run(id);
        assertThat(cheques.findById(id).orElseThrow().getStatus()).isEqualTo(statusBefore);
        assertThat(extractions.findByChequeId(id).orElseThrow().getPayload()).isEqualTo(ocrBefore);
    }
}
