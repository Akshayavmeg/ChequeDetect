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
 * All eight metrics against the historical cheque dataset (VISUAL_TRANSCRIPTION, never bank-verified), one shared service. Reference rows are tiny hand-made records:
 * no real or sealed cheque data, and nothing here tunes a threshold. Amounts / words / dates are compared only against the SAME cheque reference; names use normalised text.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "app.banking.provider=mock")
@Import(TestClockConfig.class)
class HistoricalReferenceIntegrationTest {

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
    static final String ACC = "911010049001545";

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

    /** The standard reliable cheque (account, number 100001, IFSC UTIB0MOCK01, AXIS BANK, payee Test Payee Alpha, date 2026-11-20) with OCR overrides, all readings reliable. */
    private UUID cheque(char sha, Map<String, String> overrides) throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        ((ObjectNode) root.get("fields").get("accountNumber")).put("value", ACC);
        for (var e : overrides.entrySet()) ((ObjectNode) root.get("fields").get(e.getKey())).put("value", e.getValue()).put("status", "DETECTED");
        for (String k : root.get("fields").propertyNames()) {
            ObjectNode f = (ObjectNode) root.get("fields").get(k);
            if (!f.get("value").isNull()) f.put("confidence", 0.95).put("status", "DETECTED");
        }
        return t.cheque(ValidationTestSupport.sha(sha), mapper.writeValueAsString(root), true);
    }

    private JsonNode run(UUID id) throws Exception {
        return mapper.readTree(mvc.perform(post("/api/v1/cheques/" + id + "/field-validation").header("Authorization", t.token("operator"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private void confirm(UUID id, String field, String value) throws Exception {
        mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/" + field).header("Authorization", t.token("operator")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"CORRECT\",\"value\":\"" + value + "\",\"expectedVersion\":0}")).andExpect(status().isOk());
    }

    private static JsonNode row(JsonNode run, String code) {
        for (JsonNode r : run.get("rows")) if (r.get("code").asString().equals(code)) return r;
        throw new AssertionError("no row " + code);
    }

    private static String res(JsonNode run, String code) { return row(run, code).get("result").asString(); }

    /** A hand-made historical record; null = the value was uncertain / not visible in the source (so it is never usable). */
    private void rec(String file, String split, String holder, String account, String payee, String figures, String words, String date, String number, String bank, String ifsc) {
        references.save(new ReferenceChequeRecord("VISUAL_TRANSCRIPTION_112", file, split, "VISUAL_TRANSCRIPTION", holder, account, payee, figures, words, date, number, bank, ifsc, "INSPECTED", null, "{}"));
    }

    // ---- 1. account holder name --------------------------------------------------------------------------------------------
    @Test
    void aNamePrintedNearTheSignatureIsNeverAnAccountHolderReference() throws Exception {
        rec("H1.tif", "DEVELOPMENT", "RAJARSHI PAL (printed under signature area)", ACC, null, null, null, null, "309061", null, null);
        UUID id = cheque('a', Map.of());
        confirm(id, "ACCOUNT_HOLDER_NAME", "Rajarshi Pal");
        JsonNode r = run(id);
        assertThat(res(r, "ACCOUNT_HOLDER_HISTORICAL")).isEqualTo("NOT_AVAILABLE");
        assertThat(row(r, "ACCOUNT_HOLDER_HISTORICAL").get("explanation").asString()).contains("printed near the signature").contains("not established");
        assertThat(row(r, "ACCOUNT_HOLDER_HISTORICAL").get("matchType").asString()).isEqualTo("NO_MATCH");
        assertThat(res(r, "ACCOUNT_HOLDER_NAME")).isEqualTo("NOT_AVAILABLE"); // the banking holder row is a separate check (the account is not in the mock records)
    }

    @Test
    void anExplicitlyIdentifiedHolderIsComparedForTheSameAccountOnly() throws Exception {
        rec("H2.tif", "DEVELOPMENT", "JANE ROE", ACC, null, null, null, null, "400001", null, null);
        rec("H3.tif", "DEVELOPMENT", "SOMEONE ELSE", "630801551452", null, null, null, null, "400002", null, null); // another account: not considered
        UUID id = cheque('b', Map.of());
        confirm(id, "ACCOUNT_HOLDER_NAME", "jane  roe");
        JsonNode exact = row(run(id), "ACCOUNT_HOLDER_HISTORICAL");
        assertThat(exact.get("result").asString()).isEqualTo("MATCH");
        assertThat(exact.get("matchType").asString()).isEqualTo("EXACT");
        assertThat(exact.get("explanation").asString()).contains("Not verified ownership");
        UUID close = cheque('c', Map.of());
        confirm(close, "ACCOUNT_HOLDER_NAME", "Jane Rowe");
        assertThat(res(run(close), "ACCOUNT_HOLDER_HISTORICAL")).isEqualTo("PARTIAL_MATCH");
        UUID other = cheque('d', Map.of());
        confirm(other, "ACCOUNT_HOLDER_NAME", "Entirely Different");
        assertThat(res(run(other), "ACCOUNT_HOLDER_HISTORICAL")).isEqualTo("MISMATCH");
        assertThat(res(run(cheque('e', Map.of())), "ACCOUNT_HOLDER_HISTORICAL")).isEqualTo("NOT_ASSESSED"); // nothing entered: the payee is never used instead
    }

    // ---- 2. account number is covered by AccountNumberHistoricalIntegrationTest; here: it uses the same shared service ----------
    @Test
    void theAccountNumberStillUsesTheSharedServiceWithAMatchType() throws Exception {
        rec("A1.tif", "SEALED_TEST", null, ACC, null, null, null, null, "500001", null, null);
        JsonNode h = row(run(cheque('f', Map.of())), "ACCOUNT_NUMBER_HISTORICAL");
        assertThat(h.get("result").asString()).isEqualTo("MATCH");
        assertThat(h.get("matchType").asString()).isEqualTo("EXACT");
        assertThat(h.get("referenceSource").asString()).contains("A1.tif | Sealed Test"); // the split is retained
        assertThat(h.get("explanation").asString()).contains("Sealed-test records are included for disclosure");
    }

    // ---- 3. payee name -----------------------------------------------------------------------------------------------------
    @Test
    void aPayeeFoundOnAnUnrelatedChequeIsAHistoricalMatchNotAnAuthorization() throws Exception {
        rec("P1.tif", "DEVELOPMENT", null, "630801551452", "Test Payee Alpha", null, null, null, "600001", null, null);
        rec("P2.tif", "DEVELOPMENT", null, ACC, "TEST  payee alpha.", null, null, null, "600002", null, null); // normalised: case, spaces, punctuation
        JsonNode r = run(cheque('g', Map.of("accountNumber", "999900000099"))); // not in the mock bank records: no expected / permitted payee
        JsonNode h = row(r, "PAYEE_HISTORICAL");
        assertThat(h.get("result").asString()).isEqualTo("MATCH");
        assertThat(h.get("matchType").asString()).isEqualTo("EXACT");
        assertThat(h.get("explanation").asString()).contains("2 historical cheques").contains("not an authorization").contains("separate from the account holder");
        assertThat(res(r, "PAYEE_NAME")).isEqualTo("NOT_AVAILABLE"); // authorization is NOT available: the historical match did not authorize anything
        assertThat(row(r, "PAYEE_NAME").get("explanation").asString()).contains("not used as an expectation");
    }

    @Test
    void payeeSameChequeReferenceSimilarNameDifferentNameAndBearer() throws Exception {
        rec("P3.tif", "DEVELOPMENT", null, ACC, "Real Payee", null, null, null, "100001", null, null); // same account + cheque number as the standard cheque
        JsonNode conflict = row(run(cheque('h', Map.of())), "PAYEE_HISTORICAL"); // current payee Test Payee Alpha
        assertThat(conflict.get("result").asString()).isEqualTo("MISMATCH");
        assertThat(conflict.get("matchType").asString()).isEqualTo("SAME_CHEQUE_REFERENCE");
        assertThat(row(run(cheque('i', Map.of("payeeName", "REAL PAYEE"))), "PAYEE_HISTORICAL").get("result").asString()).isEqualTo("MATCH");
        references.deleteAll();
        rec("P4.tif", "DEVELOPMENT", null, ACC, "Test Payee Alfa", null, null, null, "700001", null, null);
        assertThat(res(run(cheque('j', Map.of())), "PAYEE_HISTORICAL")).isEqualTo("PARTIAL_MATCH"); // a spelling variation is never a confirmed match
        assertThat(res(run(cheque('k', Map.of("payeeName", "Nobody Known"))), "PAYEE_HISTORICAL")).isEqualTo("NOT_AVAILABLE");
        assertThat(res(run(cheque('l', Map.of("payeeName", "Bearer"))), "PAYEE_HISTORICAL")).isEqualTo("NOT_APPLICABLE");
    }

    @Test
    void anUncertainHistoricalPayeeIsIgnored() throws Exception {
        rec("P5.tif", "DEVELOPMENT", null, ACC, null, null, null, null, "800001", null, null); // payee was uncertain in the source -> null
        assertThat(res(run(cheque('m', Map.of())), "PAYEE_HISTORICAL")).isEqualTo("NOT_AVAILABLE");
    }

    // ---- 4/5. amounts, only against the same cheque reference ---------------------------------------------------------------
    @Test
    void amountsAreComparedOnlyWithTheRecordOfTheSameCheque() throws Exception {
        rec("M1.tif", "DEVELOPMENT", null, ACC, null, "25,000/-", "Twenty Five Thousand", null, "100001", null, null);
        JsonNode same = run(cheque('n', Map.of("amountNumeric", "₹25,000", "amountWords", "twenty five thousand")));
        assertThat(res(same, "AMOUNT_FIGURES_HISTORICAL")).isEqualTo("MATCH");
        assertThat(row(same, "AMOUNT_FIGURES_HISTORICAL").get("matchType").asString()).isEqualTo("SAME_CHEQUE_REFERENCE");
        assertThat(row(same, "AMOUNT_FIGURES").get("extracted").asString()).isEqualTo("₹25,000"); // original text preserved
        assertThat(res(same, "AMOUNT_WORDS_HISTORICAL")).isEqualTo("MATCH");
        JsonNode diff = run(cheque('o', Map.of("amountNumeric", "35,000", "amountWords", "Thirty Five Thousand")));
        assertThat(res(diff, "AMOUNT_FIGURES_HISTORICAL")).isEqualTo("MISMATCH");
        assertThat(row(diff, "AMOUNT_FIGURES_HISTORICAL").get("explanation").asString()).contains("Neither is assumed correct");
        assertThat(res(diff, "AMOUNT_WORDS_HISTORICAL")).isEqualTo("MISMATCH");
        assertThat(res(diff, "FIGURES_VS_WORDS")).isEqualTo("MATCH"); // the current cheque is internally consistent; only the history conflicts
        JsonNode reworded = run(cheque('p', Map.of("amountNumeric", "25000", "amountWords", "Twenty Five Thousand rupees only")));
        assertThat(res(reworded, "AMOUNT_WORDS_HISTORICAL")).isEqualTo("PARTIAL_MATCH"); // same amount, different wording
    }

    @Test
    void anUnrelatedChequesAmountOrDateIsNeverAnExpectedValue() throws Exception {
        rec("U1.tif", "DEVELOPMENT", null, ACC, "Someone", "99,999", "Ninety Nine Thousand Nine Hundred Ninety Nine", "2020-01-01", "100099", null, null); // same account, other cheque number
        JsonNode r = run(cheque('q', Map.of("amountNumeric", "25,000", "amountWords", "Twenty Five Thousand")));
        assertThat(res(r, "AMOUNT_FIGURES_HISTORICAL")).isEqualTo("NOT_AVAILABLE");
        assertThat(res(r, "AMOUNT_WORDS_HISTORICAL")).isEqualTo("NOT_AVAILABLE");
        assertThat(res(r, "CHEQUE_DATE_HISTORICAL")).isEqualTo("NOT_AVAILABLE");
        assertThat(row(r, "AMOUNT_FIGURES_HISTORICAL").get("explanation").asString()).contains("another cheque's amount is not an expected value");
    }

    @Test
    void anUncertainHistoricalAmountOrDateIsInconclusiveNotAMismatch() throws Exception {
        rec("U2.tif", "DEVELOPMENT", null, ACC, null, null, null, null, "100001", null, null); // same cheque, amount / words / date uncertain in the source
        JsonNode r = run(cheque('r', Map.of("amountNumeric", "25,000", "amountWords", "Twenty Five Thousand")));
        assertThat(res(r, "AMOUNT_FIGURES_HISTORICAL")).isEqualTo("INCONCLUSIVE");
        assertThat(res(r, "AMOUNT_WORDS_HISTORICAL")).isEqualTo("INCONCLUSIVE");
        assertThat(res(r, "CHEQUE_DATE_HISTORICAL")).isEqualTo("INCONCLUSIVE");
    }

    // ---- 6. cheque date: the historical comparison is separate from the date policy ------------------------------------------
    @Test
    void theDateIsComparedWithTheSameChequeAndStaysSeparateFromThePolicy() throws Exception {
        rec("D1.tif", "DEVELOPMENT", null, ACC, null, null, null, "2026-11-20", "100001", null, null);
        JsonNode ok = run(cheque('s', Map.of("chequeDate", "2026-11-20")));
        assertThat(res(ok, "CHEQUE_DATE_HISTORICAL")).isEqualTo("MATCH");
        JsonNode other = run(cheque('t', Map.of("chequeDate", "2026-11-21")));
        assertThat(res(other, "CHEQUE_DATE_HISTORICAL")).isEqualTo("MISMATCH");
        assertThat(res(other, "CHEQUE_DATE")).isEqualTo("MATCH"); // the policy check is unaffected by the history
        JsonNode stale = run(cheque('u', Map.of("chequeDate", "2026-06-01")));
        assertThat(res(stale, "CHEQUE_DATE")).isEqualTo("MISMATCH"); // policy: stale-dated
        assertThat(res(stale, "CHEQUE_DATE_HISTORICAL")).isEqualTo("MISMATCH");
        assertThat(res(run(cheque('v', Map.of("chequeDate", "03/04/2026"))), "CHEQUE_DATE_HISTORICAL")).isEqualTo("NOT_ASSESSED"); // ambiguous: not guessed
        assertThat(res(run(cheque('w', Map.of("chequeDate", "2026-02-30"))), "CHEQUE_DATE_HISTORICAL")).isEqualTo("NOT_ASSESSED"); // impossible date
    }

    // ---- 7. cheque number ---------------------------------------------------------------------------------------------------
    @Test
    void aDuplicateCandidateIsDistinguishedFromANumberOnAnotherAccountsCheque() throws Exception {
        rec("N1.tif", "DEVELOPMENT", null, ACC, null, null, null, null, "100001", null, null);
        JsonNode dup = row(run(cheque('x', Map.of())), "CHEQUE_NUMBER_HISTORICAL");
        assertThat(dup.get("result").asString()).isEqualTo("MISMATCH");
        assertThat(dup.get("matchType").asString()).isEqualTo("DUPLICATE_CANDIDATE");
        assertThat(dup.get("explanation").asString()).contains("not proof of fraud");
        references.deleteAll();
        rec("N2.tif", "DEVELOPMENT", null, "630801551452", null, null, null, null, "100001", null, null); // same number, other account
        JsonNode other = row(run(cheque('y', Map.of())), "CHEQUE_NUMBER_HISTORICAL");
        assertThat(other.get("result").asString()).isEqualTo("PARTIAL_MATCH");
        assertThat(other.get("matchType").asString()).isEqualTo("SAME_NUMBER_OTHER_ACCOUNT");
        assertThat(other.get("explanation").asString()).contains("Not a duplicate");
        references.deleteAll();
        assertThat(res(run(cheque('z', Map.of())), "CHEQUE_NUMBER_HISTORICAL")).isEqualTo("NOT_AVAILABLE");
    }

    @Test
    void leadingZeroChequeNumbersAreExactAndAnInvalidNumberIsNotAssessed() throws Exception {
        rec("N3.tif", "DEVELOPMENT", null, ACC, null, null, null, null, "000123", null, null);
        assertThat(res(run(cheque('A', Map.of("chequeNumber", "000123"))), "CHEQUE_NUMBER_HISTORICAL")).isEqualTo("MISMATCH"); // exact: same account + number
        assertThat(res(run(cheque('B', Map.of("chequeNumber", "000124"))), "CHEQUE_NUMBER_HISTORICAL")).isEqualTo("NOT_AVAILABLE"); // one off: no approximate matching
        assertThat(res(run(cheque('C', Map.of("chequeNumber", "123"))), "CHEQUE_NUMBER_HISTORICAL")).isEqualTo("NOT_ASSESSED"); // not 6 digits
    }

    // ---- 8. bank name and IFSC ----------------------------------------------------------------------------------------------
    @Test
    void bankNameAndIfscArePairedAndConflictsAreFound() throws Exception {
        rec("B1.tif", "DEVELOPMENT", null, ACC, null, null, null, null, "900001", "Axis Bank Ltd (Mehdipatnam, Hyderabad branch)", "UTIB0MOCK01");
        JsonNode pair = row(run(cheque('D', Map.of())), "BANK_IFSC_HISTORICAL"); // AXIS BANK + UTIB0MOCK01
        assertThat(pair.get("result").asString()).isEqualTo("MATCH");
        assertThat(pair.get("explanation").asString()).contains("does not prove an active branch or account");
        JsonNode conflict = row(run(cheque('E', Map.of("bankName", "CANARA BANK"))), "BANK_IFSC_HISTORICAL"); // this IFSC is on an Axis cheque
        assertThat(conflict.get("result").asString()).isEqualTo("MISMATCH");
        assertThat(conflict.get("matchType").asString()).isEqualTo("CONFLICT");
        JsonNode otherBranch = row(run(cheque('F', Map.of("ifsc", "UTIB0MOCK02"))), "BANK_IFSC_HISTORICAL"); // bank known, IFSC not seen
        assertThat(otherBranch.get("result").asString()).isEqualTo("PARTIAL_MATCH");
        assertThat(res(run(cheque('G', Map.of("ifsc", "UTIB1MOCK01"))), "BANK_IFSC_HISTORICAL")).isEqualTo("NOT_ASSESSED"); // invalid format
        references.deleteAll();
        assertThat(res(run(cheque('H', Map.of())), "BANK_IFSC_HISTORICAL")).isEqualTo("NOT_AVAILABLE");
    }

    @Test
    void uncertainHistoricalBankValuesAreIgnored() throws Exception {
        rec("B2.tif", "DEVELOPMENT", null, ACC, null, null, null, null, "900002", null, "UTIB0MOCK01"); // bank name uncertain -> null: the pair cannot be formed
        assertThat(res(run(cheque('I', Map.of())), "BANK_IFSC_HISTORICAL")).isEqualTo("NOT_AVAILABLE");
    }

    // ---- cross-cutting: provenance, banking separation, OCR preservation, idempotence ---------------------------------------
    @Test
    void everyHistoricalRowCarriesProvenanceAndNothingBlursHistoryWithBanking() throws Exception {
        rec("X1.tif", "DEVELOPMENT", "JANE ROE", ACC, "Test Payee Alpha", "10,000", "Ten Thousand", "2026-11-20", "100001", "Axis Bank Ltd", "UTIB0MOCK01");
        JsonNode r = run(cheque('J', Map.of("amountNumeric", "10,000", "amountWords", "Ten Thousand")));
        for (String code : new String[] {"ACCOUNT_NUMBER_HISTORICAL", "CHEQUE_DATE_HISTORICAL", "BANK_IFSC_HISTORICAL", "PAYEE_HISTORICAL", "AMOUNT_FIGURES_HISTORICAL", "AMOUNT_WORDS_HISTORICAL"}) {
            JsonNode h = row(r, code);
            assertThat(h.get("result").asString()).isEqualTo("MATCH");
            assertThat(h.get("referenceProvenance").asString()).isEqualTo("VISUAL_TRANSCRIPTION");
            assertThat(h.get("referenceSource").asString()).startsWith("IDRBT Cheque Image Dataset :: X1.tif | Development");
            assertThat(h.get("matchType").asString()).isNotBlank();
        }
        assertThat(res(r, "CHEQUE_NUMBER_HISTORICAL")).isEqualTo("MISMATCH"); // the same account and number is a duplicate candidate, not a match
        assertThat(row(r, "CHEQUE_NUMBER_HISTORICAL").get("referenceProvenance").asString()).isEqualTo("VISUAL_TRANSCRIPTION");
        // the banking / authorization checks are separate rows with their own provenance: none of them was changed by the history
        assertThat(row(r, "ACCOUNT_NUMBER").get("referenceProvenance").asString()).isEqualTo("MOCK");
        assertThat(res(r, "ACCOUNT_NUMBER")).isEqualTo("NOT_AVAILABLE"); // the historical MATCH did not make the account a banking match: ACC is not in the mock banking records
    }

    @Test
    void originalOcrIsPreservedAndTheComparisonIsIdempotent() throws Exception {
        rec("O1.tif", "DEVELOPMENT", null, ACC, "Test Payee Alpha", "10,000", "Ten Thousand", "2026-11-20", "100001", "Axis Bank Ltd", "UTIB0MOCK01");
        UUID id = cheque('K', Map.of("amountNumeric", "10,000"));
        String before = extractions.findByChequeId(id).orElseThrow().getPayload();
        JsonNode one = run(id);
        JsonNode two = run(id);
        assertThat(two.get("reused").asBoolean()).isTrue(); // same inputs, same records: no second run, no duplicate rows
        assertThat(two.get("runNumber").asInt()).isEqualTo(one.get("runNumber").asInt());
        assertThat(fvRuns.findByChequeIdOrderByRunNumberDesc(id)).hasSize(1);
        assertThat(extractions.findByChequeId(id).orElseThrow().getPayload()).isEqualTo(before);
        JsonNode latest = mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/field-validation").header("Authorization", t.token("reviewer"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(row(latest, "CHEQUE_NUMBER_HISTORICAL").get("matchType").asString()).isEqualTo("DUPLICATE_CANDIDATE"); // the match type is stored, not just computed
    }

    @Test
    void aLowConfidenceReadingIsNeverEvidenceForAnyHistoricalRow() throws Exception {
        rec("L1.tif", "DEVELOPMENT", null, ACC, "Test Payee Alpha", null, null, null, "100001", "Axis Bank Ltd", "UTIB0MOCK01");
        UUID id = t.cheque(ValidationTestSupport.sha('L'), t.goodPayload().replace("999900000001", ACC), true); // fixture confidences are 0.80
        JsonNode r = run(id);
        assertThat(res(r, "PAYEE_HISTORICAL")).isEqualTo("INCONCLUSIVE");
        assertThat(row(r, "PAYEE_HISTORICAL").get("explanation").asString()).contains("low-confidence OCR reading");
    }

    // ---- cheque series: simple presence in the supplied dataset ----------------------------------------------------------------
    @Test
    void chequeSeriesIsMatchWhenTheNumberIsInTheDatasetMismatchWhenNotAndNotAvailableWhenMissing() throws Exception {
        rec("S1.tif", "DEVELOPMENT", null, "630801551452", null, null, null, null, "000123", null, null); // another account: presence is all that counts
        JsonNode hit = row(run(cheque('S', Map.of("chequeNumber", "000123"))), "CHEQUE_SERIES_DATASET");
        assertThat(hit.get("result").asString()).isEqualTo("MATCH");
        assertThat(hit.get("extracted").asString()).isEqualTo("000123"); // leading zeros kept, original OCR shown
        assertThat(hit.get("explanation").asString()).contains("supplied historical dataset").contains("not verification against a bank-issued cheque series");
        assertThat(hit.get("referenceProvenance").asString()).isEqualTo("VISUAL_TRANSCRIPTION");
        JsonNode miss = row(run(cheque('T', Map.of("chequeNumber", "000124"))), "CHEQUE_SERIES_DATASET"); // one digit off: exact only
        assertThat(miss.get("result").asString()).isEqualTo("MISMATCH");
        assertThat(miss.get("explanation").asString()).contains("does not mean the cheque is invalid");
        assertThat(row(run(cheque('U', Map.of("chequeNumber", "000 123"))), "CHEQUE_SERIES_DATASET").get("result").asString()).isEqualTo("MATCH"); // separators removed, digits unchanged
        assertThat(row(run(cheque('V', Map.of("chequeNumber", "12"))), "CHEQUE_SERIES_DATASET").get("result").asString()).isEqualTo("MISMATCH"); // readable, but not in the dataset
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        ((ObjectNode) root.get("fields").get("chequeNumber")).putNull("value").put("status", "NOT_FOUND");
        UUID none = t.cheque(ValidationTestSupport.sha('W'), mapper.writeValueAsString(root), true);
        assertThat(row(run(none), "CHEQUE_SERIES_DATASET").get("result").asString()).isEqualTo("NOT_AVAILABLE"); // missing OCR number
        assertThat(extractions.findByChequeId(none).orElseThrow().getPayload()).contains("\"chequeNumber\""); // OCR untouched
    }

    // ---- account status from the supplied dataset ----------------------------------------------------------------------------------
    private void recStatus(String file, String account, String status) {
        var r = new ReferenceChequeRecord("VISUAL_TRANSCRIPTION_112", file, "DEVELOPMENT", "VISUAL_TRANSCRIPTION", null, account, null, null, null, null, "000999", null, null, "INSPECTED", null, "{}");
        r.setAccountStatus(status);
        references.save(r);
    }

    @Test
    void accountStatusFollowsTheExactAccountNumber_closedInactiveActiveAndNotAvailable() throws Exception {
        recStatus("T1.tif", "30002010108841", "CLOSED");
        recStatus("T2.tif", "30002010108841", "CLOSED"); // every cheque of one account carries the same status
        recStatus("T3.tif", "630801551452", "INACTIVE");
        recStatus("T4.tif", ACC, "ACTIVE");
        JsonNode closed = row(run(cheque('1', Map.of("accountNumber", "30002010108841"))), "ACCOUNT_STATUS_DATASET");
        assertThat(closed.get("reference").asString()).isEqualTo("CLOSED");
        assertThat(closed.get("extracted").asString()).isEqualTo("30002010108841");
        assertThat(closed.get("explanation").asString()).contains("not evidence of fraud");
        JsonNode inactive = row(run(cheque('2', Map.of("accountNumber", "6308 0155-1452"))), "ACCOUNT_STATUS_DATASET"); // spaces / hyphens only
        assertThat(inactive.get("reference").asString()).isEqualTo("INACTIVE");
        assertThat(inactive.get("result").asString()).isEqualTo("MISMATCH"); // not active; never described as fraud
        JsonNode active = row(run(cheque('3', Map.of())), "ACCOUNT_STATUS_DATASET");
        assertThat(active.get("reference").asString()).isEqualTo("ACTIVE");
        assertThat(active.get("result").asString()).isEqualTo("MATCH");
        JsonNode notFound = row(run(cheque('4', Map.of("accountNumber", "911010049001546"))), "ACCOUNT_STATUS_DATASET"); // one digit off: never partial
        assertThat(notFound.get("result").asString()).isEqualTo("NOT_AVAILABLE");
        assertThat(notFound.get("reference").isNull()).isTrue();
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        ((ObjectNode) root.get("fields").get("accountNumber")).putNull("value").put("status", "NOT_FOUND");
        UUID none = t.cheque(ValidationTestSupport.sha('5'), mapper.writeValueAsString(root), true);
        assertThat(row(run(none), "ACCOUNT_STATUS_DATASET").get("result").asString()).isEqualTo("NOT_AVAILABLE"); // unreadable / missing
        assertThat(extractions.findByChequeId(none).orElseThrow().getPayload()).contains("\"accountNumber\""); // OCR untouched
    }

    // ---- date window (account-number rule) and payee (same-account reference) ----------------------------------------------------------
    @Test
    void dateWindowIsValidWhenTheAccountExistsInTheDatasetAndNotValidOtherwise() throws Exception {
        recStatus("D1.tif", ACC, "ACTIVE");
        JsonNode valid = row(run(cheque('a', Map.of("chequeDate", "2020-01-01"))), "DATE_WINDOW_DATASET"); // an old date: no threshold is applied
        assertThat(valid.get("result").asString()).isEqualTo("MATCH");
        assertThat(valid.get("explanation").asString()).startsWith("VALID").contains("no date threshold");
        assertThat(valid.get("extracted").asString()).isEqualTo("2020-01-01"); // original OCR date shown
        JsonNode notValid = row(run(cheque('b', Map.of("accountNumber", "911010049001546"))), "DATE_WINDOW_DATASET");
        assertThat(notValid.get("result").asString()).isEqualTo("MISMATCH");
        assertThat(notValid.get("explanation").asString()).startsWith("NOT_VALID");
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        ((ObjectNode) root.get("fields").get("accountNumber")).putNull("value").put("status", "NOT_FOUND");
        assertThat(row(run(t.cheque(ValidationTestSupport.sha('c'), mapper.writeValueAsString(root), true)), "DATE_WINDOW_DATASET").get("explanation").asString()).startsWith("NOT_VALID");
    }

    private void recPayee(String file, String account, String chequeNumber, String payee) {
        references.save(new ReferenceChequeRecord("VISUAL_TRANSCRIPTION_112", file, "DEVELOPMENT", "VISUAL_TRANSCRIPTION", null, account, payee, null, null, null, chequeNumber, null, null, "INSPECTED", null, "{}"));
    }

    private JsonNode payeeRow(UUID id) throws Exception { return row(run(id), "PAYEE_DATASET"); }

    @Test
    void payeeIsComparedWithTheReferencePayeeOfTheSameChequeNumber_notTheAccount() throws Exception {
        recPayee("P1.tif", ACC, "100001", "Test  Payee Alpha");
        recPayee("P2.tif", ACC, "100001", "test payee alpha "); // a duplicate record with the same name after normalisation: not a conflict
        recPayee("P3.tif", ACC, "555555", "Someone Else");       // same account, other cheque number: never used
        JsonNode valid = payeeRow(cheque('d', Map.of())); // OCR cheque 100001, payee "Test Payee Alpha"
        assertThat(valid.get("result").asString()).isEqualTo("MATCH");
        assertThat(valid.get("explanation").asString()).startsWith("VALID").contains("cheque number").contains("not establish beneficiary authorization");
        assertThat(valid.get("extracted").asString()).isEqualTo("Test Payee Alpha"); // original OCR value kept
        assertThat(valid.get("reference").asString()).isEqualTo("Test  Payee Alpha");  // original reference kept
        JsonNode invalid = payeeRow(cheque('e', Map.of("payeeName", "Another Name")));
        assertThat(invalid.get("result").asString()).isEqualTo("MISMATCH");
        assertThat(invalid.get("explanation").asString()).startsWith("INVALID").contains("not evidence of fraud");
        // the account number is not a key: another (even unknown) account with the same cheque number still finds the cheque's own record
        assertThat(payeeRow(cheque('f', Map.of("accountNumber", "999900000099"))).get("result").asString()).isEqualTo("MATCH");
        // unmatched cheque number: nothing is borrowed from the account's other cheques
        JsonNode unmatched = payeeRow(cheque('g', Map.of("chequeNumber", "999999")));
        assertThat(unmatched.get("result").asString()).isEqualTo("NOT_AVAILABLE");
        assertThat(unmatched.get("explanation").asString()).contains("No record with this cheque number");
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        ((ObjectNode) root.get("fields").get("chequeNumber")).putNull("value").put("status", "NOT_FOUND");
        JsonNode noNumber = row(run(t.cheque(ValidationTestSupport.sha('h'), mapper.writeValueAsString(root), true)), "PAYEE_DATASET"); // cheque number missing
        assertThat(noNumber.get("result").asString()).isEqualTo("NOT_AVAILABLE");
        assertThat(noNumber.get("explanation").asString()).contains("cheque number is missing");
        ObjectNode root2 = (ObjectNode) mapper.readTree(t.goodPayload());
        ((ObjectNode) root2.get("fields").get("payeeName")).putNull("value").put("status", "NOT_FOUND");
        assertThat(row(run(t.cheque(ValidationTestSupport.sha('i'), mapper.writeValueAsString(root2), true)), "PAYEE_DATASET").get("result").asString()).isEqualTo("NOT_AVAILABLE"); // payee missing
        recPayee("P4.tif", ACC, "100001", "A Different Payee"); // now the cheque number has two different reference payees
        JsonNode conflict = payeeRow(cheque('j', Map.of()));
        assertThat(conflict.get("result").asString()).isEqualTo("NOT_AVAILABLE");
        assertThat(conflict.get("matchType").asString()).isEqualTo("CONFLICT");
        assertThat(conflict.get("explanation").asString()).contains("2 different payee names for this cheque number");
    }

    @Test
    void payeeLeadingZerosAreKeptAndAReferenceWithoutAPayeeIsNotAvailable() throws Exception {
        recPayee("L1.tif", ACC, "000777", "Zero Payee");
        recPayee("L2.tif", ACC, "000888", null); // a record that exists but has no payee
        JsonNode zero = payeeRow(cheque('k', Map.of("chequeNumber", "000777", "payeeName", "Zero Payee")));
        assertThat(zero.get("result").asString()).isEqualTo("MATCH");
        assertThat(payeeRow(cheque('l', Map.of("chequeNumber", "000778", "payeeName", "Zero Payee"))).get("result").asString()).isEqualTo("NOT_AVAILABLE"); // 000778 is not 000777 (exact)
        JsonNode noPayee = payeeRow(cheque('m', Map.of("chequeNumber", "000888")));
        assertThat(noPayee.get("result").asString()).isEqualTo("NOT_AVAILABLE");
        assertThat(noPayee.get("explanation").asString()).contains("has no usable payee");
    }

    // ---- duplicate: the account number already exists among previously uploaded cheques of this application ------------------------------
    @Test
    void duplicateAccountUsesPreviouslyUploadedChequesOnlyAndExcludesTheCurrentOne() throws Exception {
        references.deleteAll();
        recStatus("H.tif", "630801551452", "ACTIVE"); // the historical dataset must play no part
        UUID first = cheque('x', Map.of("accountNumber", "0630801551452")); // leading zero kept
        JsonNode alone = row(run(first), "DUPLICATE_ACCOUNT");
        assertThat(alone.get("result").asString()).isEqualTo("MATCH"); // only cheque with this account: itself excluded
        assertThat(alone.get("explanation").asString()).startsWith("VALID");
        UUID second = cheque('y', Map.of("accountNumber", "0630 801551-452"));
        JsonNode dup = row(run(second), "DUPLICATE_ACCOUNT");
        assertThat(dup.get("result").asString()).isEqualTo("MISMATCH");
        assertThat(dup.get("explanation").asString()).startsWith("DUPLICATE: 1 previously uploaded cheque has").contains("not proof of a duplicate cheque or fraud");
        assertThat(dup.get("extracted").asString()).isEqualTo("0630 801551-452"); // original OCR text kept
        assertThat(dup.get("matchType").asString()).isEqualTo("EXACT");
        assertThat(row(run(first), "DUPLICATE_ACCOUNT").get("result").asString()).isEqualTo("MATCH"); // the earlier cheque is not a duplicate of a later one
        assertThat(row(run(cheque('z', Map.of("accountNumber", "630801551452"))), "DUPLICATE_ACCOUNT").get("result").asString()).isEqualTo("MATCH"); // without the leading zero it is a different number
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        ((ObjectNode) root.get("fields").get("accountNumber")).putNull("value").put("status", "NOT_FOUND");
        assertThat(row(run(t.cheque(ValidationTestSupport.sha('w'), mapper.writeValueAsString(root), true)), "DUPLICATE_ACCOUNT").get("result").asString()).isEqualTo("NOT_AVAILABLE");
    }
}
