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
 * Account number against the imported historical cheque dataset (VISUAL_TRANSCRIPTION, never bank-verified), kept separate from the banking-record check.
 * Exact normalized match only; uncertain / not-visible dataset values are ignored; repeated account numbers are handled; nothing here proves ownership or status.
 * Reference rows are tiny hand-made records (no real or sealed cheque data).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "app.banking.provider=mock")
@Import(TestClockConfig.class)
class AccountNumberHistoricalIntegrationTest {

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

    private UUID cheque(char sha, String account) throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        ObjectNode f = (ObjectNode) root.get("fields").get("accountNumber");
        f.put("value", account).put("confidence", 0.95).put("status", "DETECTED");
        return t.cheque(ValidationTestSupport.sha(sha), mapper.writeValueAsString(root), true);
    }

    private JsonNode run(UUID id) throws Exception {
        return mapper.readTree(mvc.perform(post("/api/v1/cheques/" + id + "/field-validation").header("Authorization", t.token("operator"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static JsonNode row(JsonNode run, String code) {
        for (JsonNode r : run.get("rows")) if (r.get("code").asString().equals(code)) return r;
        throw new AssertionError("no row " + code);
    }

    private void ref(String file, String split, String account, String uncertain) {
        references.save(new ReferenceChequeRecord("VISUAL_TRANSCRIPTION_112", file, split, "VISUAL_TRANSCRIPTION", null, account, null, null, null, null, null, null, null, "INSPECTED", uncertain, "{}"));
    }

    @Test
    void exactMatchInTheDevelopmentDatasetNamesTheSourceChequeSplitAndProvenance() throws Exception {
        ref("Cheque 309061.tif", "DEVELOPMENT", "911010049001545", null);
        JsonNode r = run(cheque('a', "911010049001545"));
        JsonNode h = row(r, "ACCOUNT_NUMBER_HISTORICAL");
        assertThat(h.get("result").asString()).isEqualTo("MATCH");
        assertThat(h.get("extracted").asString()).isEqualTo("911010049001545");
        assertThat(h.get("reference").asString()).isEqualTo("911010049001545");
        assertThat(h.get("referenceSource").asString()).startsWith("IDRBT Cheque Image Dataset :: ").contains("Cheque 309061.tif | Development");
        assertThat(h.get("referenceProvenance").asString()).isEqualTo("VISUAL_TRANSCRIPTION"); // never bank-verified
        assertThat(h.get("explanation").asString()).contains("historical image reference only").contains("ownership and banking status are not verified");
        assertThat(h.get("explanation").asString()).doesNotContain("Sealed-test records are shown"); // none here
    }

    @Test
    void exactMatchInTheSealedTestDatasetDisclosesTheSplit() throws Exception {
        ref("Cheque 309070.tif", "SEALED_TEST", "911010049001545", null);
        JsonNode h = row(run(cheque('b', "911010049001545")), "ACCOUNT_NUMBER_HISTORICAL");
        assertThat(h.get("result").asString()).isEqualTo("MATCH");
        assertThat(h.get("referenceSource").asString()).contains("Cheque 309070.tif | Sealed Test").endsWith("splits=Sealed Test 1");
        assertThat(h.get("explanation").asString()).contains("0 development, 1 sealed test").contains("not used to tune any rule");
    }

    @Test
    void notFoundIsNotAvailableAndAnAlmostEqualNumberIsNeverMatched() throws Exception {
        ref("Cheque 309061.tif", "DEVELOPMENT", "911010049001545", null);
        JsonNode h = row(run(cheque('c', "911010049001546")), "ACCOUNT_NUMBER_HISTORICAL"); // one digit off: no approximate matching
        assertThat(h.get("result").asString()).isEqualTo("NOT_AVAILABLE");
        assertThat(h.get("reference").isNull()).isTrue();
        assertThat(h.get("explanation").asString()).contains("No reliable historical reference").contains("not a bank verification");
        references.deleteAll();
        JsonNode empty = row(run(cheque('d', "911010049001545")), "ACCOUNT_NUMBER_HISTORICAL");
        assertThat(empty.get("result").asString()).isEqualTo("NOT_AVAILABLE");
        assertThat(empty.get("explanation").asString()).contains("No historical cheque dataset has been imported");
    }

    @Test
    void uncertainAndNotVisibleAccountNumbersInTheDatasetAreIgnored() throws Exception {
        // the importer stores an uncertain / not visible value as null and lists it: such records can never match
        ref("Cheque 000001.tif", "DEVELOPMENT", null, "UNCERTAIN: Account Number");
        ref("Cheque 000002.tif", "DEVELOPMENT", null, "NOT_VISIBLE: Account Number");
        ref("Cheque 000003.tif", "DEVELOPMENT", "911010049001545", null);
        JsonNode h = row(run(cheque('e', "911010049001545")), "ACCOUNT_NUMBER_HISTORICAL");
        assertThat(h.get("result").asString()).isEqualTo("MATCH");
        assertThat(h.get("referenceSource").asString()).contains("Cheque 000003.tif").doesNotContain("000001").doesNotContain("000002");
        assertThat(h.get("explanation").asString()).contains("1 cheque").contains("2 dataset record(s) were ignored because their account number was uncertain or not visible");
        references.deleteAll();
        ref("Cheque 000001.tif", "DEVELOPMENT", null, "UNCERTAIN: Account Number");
        JsonNode none = row(run(cheque('f', "911010049001545")), "ACCOUNT_NUMBER_HISTORICAL");
        assertThat(none.get("result").asString()).isEqualTo("NOT_AVAILABLE"); // an uncertain record is not a reference
        assertThat(none.get("explanation").asString()).contains("1 dataset record(s) were ignored");
    }

    @Test
    void leadingZerosArePreserved() throws Exception {
        ref("Cheque 000010.tif", "DEVELOPMENT", "0123456789", null);
        assertThat(row(run(cheque('g', "0123456789")), "ACCOUNT_NUMBER_HISTORICAL").get("result").asString()).isEqualTo("MATCH");
        JsonNode stripped = row(run(cheque('h', "123456789")), "ACCOUNT_NUMBER_HISTORICAL"); // the same digits without the leading zero are a different number
        assertThat(stripped.get("result").asString()).isEqualTo("NOT_AVAILABLE");
        assertThat(row(run(cheque('i', "0123 4567-89")), "ACCOUNT_NUMBER_HISTORICAL").get("result").asString()).isEqualTo("MATCH"); // only spaces and hyphens are normalised away
    }

    @Test
    void manyChequesMayShareOneAccountNumberAndAllAreCountedWithoutModifyingAnyRecord() throws Exception {
        ref("Cheque 100001.tif", "DEVELOPMENT", "911010049001545", null);
        ref("Cheque 100002.tif", "DEVELOPMENT", "911010049001545", null);
        ref("Cheque 100003.tif", "SEALED_TEST", "911010049001545", null);
        ref("Cheque 100004.tif", "DEVELOPMENT", "911010049001545", null);
        ref("Cheque 100005.tif", "DEVELOPMENT", "630801551452", null);
        long before = references.count();
        JsonNode h = row(run(cheque('j', "911010049001545")), "ACCOUNT_NUMBER_HISTORICAL");
        assertThat(h.get("result").asString()).isEqualTo("MATCH");
        assertThat(h.get("explanation").asString()).contains("4 cheques (3 development, 1 sealed test)");
        assertThat(h.get("referenceSource").asString()).contains("Cheque 100001.tif | Development").contains("+1 more").doesNotContain("100005");
        assertThat(h.get("referenceSource").asString()).doesNotContain("Cheque 100003.tif"); // development records are listed first; the sealed one is not among the three shown
        assertThat(h.get("referenceSource").asString()).endsWith("splits=Development 3, Sealed Test 1"); // but the split breakdown always includes it
        assertThat(references.count()).isEqualTo(before);
        assertThat(references.findByAccountNumber("911010049001545")).hasSize(4);
    }

    @Test
    void bankingVerificationStaysSeparateFromTheHistoricalMatch() throws Exception {
        ref("Cheque 200001.tif", "DEVELOPMENT", "911010049001545", null);
        // in the dataset but NOT in the fictional mock banking records: historical MATCH, banking NOT_AVAILABLE - the dataset is never a bank record
        JsonNode a = run(cheque('k', "911010049001545"));
        assertThat(row(a, "ACCOUNT_NUMBER_HISTORICAL").get("result").asString()).isEqualTo("MATCH");
        JsonNode bank = row(a, "ACCOUNT_NUMBER");
        assertThat(bank.get("result").asString()).isEqualTo("NOT_AVAILABLE");
        assertThat(bank.get("referenceSource").asString()).contains("MOCK").doesNotContain("IDRBT");
        assertThat(bank.get("referenceProvenance").asString()).isEqualTo("MOCK");
        assertThat(bank.get("explanation").asString()).doesNotContain("historical");
        assertThat(row(a, "ACCOUNT_HOLDER_NAME").get("result").asString()).isEqualTo("NOT_AVAILABLE"); // a dataset match is not proof of an account holder
        assertThat(row(a, "CHEQUE_NUMBER").get("result").asString()).isEqualTo("NOT_AVAILABLE"); // nor does it supply an issued series
        // in the mock banking records but NOT in the dataset: banking MATCH (development reference only), historical NOT_AVAILABLE
        JsonNode m = run(cheque('l', "999900000001"));
        assertThat(row(m, "ACCOUNT_NUMBER").get("result").asString()).isEqualTo("MATCH");
        assertThat(row(m, "ACCOUNT_NUMBER").get("referenceSource").asString()).contains("MOCK");
        assertThat(row(m, "ACCOUNT_NUMBER_HISTORICAL").get("result").asString()).isEqualTo("NOT_AVAILABLE");
    }

    @Test
    void originalOcrIsUnchangedAndAnOperatorConfirmedNumberTakesPrecedence() throws Exception {
        ref("Cheque 300001.tif", "DEVELOPMENT", "911010049001545", null);
        UUID id = cheque('m', "911010049001999"); // OCR read a wrong number
        String ocrBefore = extractions.findByChequeId(id).orElseThrow().getPayload();
        assertThat(row(run(id), "ACCOUNT_NUMBER_HISTORICAL").get("result").asString()).isEqualTo("NOT_AVAILABLE");
        mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/ACCOUNT_NUMBER").header("Authorization", t.token("operator")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"CORRECT\",\"value\":\"911010049001545\",\"expectedVersion\":0}")).andExpect(status().isOk());
        JsonNode h = row(run(id), "ACCOUNT_NUMBER_HISTORICAL");
        assertThat(h.get("result").asString()).isEqualTo("MATCH");
        assertThat(h.get("extractedBasis").asString()).isEqualTo("operator-corrected");
        assertThat(extractions.findByChequeId(id).orElseThrow().getPayload()).isEqualTo(ocrBefore); // original OCR untouched
        assertThat(mapper.readTree(ocrBefore).get("fields").get("accountNumber").get("value").asString()).isEqualTo("911010049001999");
    }

    @Test
    void aLowConfidenceReadingIsNotEvidenceForTheHistoricalMatchEither() throws Exception {
        ref("Cheque 400001.tif", "DEVELOPMENT", "911010049001545", null);
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        ((ObjectNode) root.get("fields").get("accountNumber")).put("value", "911010049001545"); // fixture confidence is 0.80 (< 0.90)
        UUID id = t.cheque(ValidationTestSupport.sha('n'), mapper.writeValueAsString(root), true);
        JsonNode h = row(run(id), "ACCOUNT_NUMBER_HISTORICAL");
        assertThat(h.get("result").asString()).isEqualTo("INCONCLUSIVE");
        assertThat(h.get("explanation").asString()).contains("low-confidence OCR reading").contains("would be MATCH");
    }
}
