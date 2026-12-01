package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.anomaly.AnomalyModule;
import com.massmutual.cheque.fraud.FraudModule;
import com.massmutual.cheque.fraud.ModuleResult;
import com.massmutual.cheque.fraud.ModuleStatus;
import com.massmutual.cheque.fraud.Strength;
import com.massmutual.cheque.fraud.Tier;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import com.massmutual.cheque.validation.banking.MockBankingTestDb;
import java.sql.Connection;
import java.time.LocalDate;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * M7 Stage 3: the anomaly module against invented records through the real M5 flow, the real read port and (in one test) the whole fraud engine
 * and API. ANOMALY is switched on by THIS test's property only; every shipped configuration keeps it off. Mock accounts, generic numbers,
 * no cheque image, no IDRBT, no real data.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.banking.provider=mock", "app.fraud.modules.ANOMALY=true"})
@Import(TestClockConfig.class)
class AnomalyModuleIntegrationTest {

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
    @Autowired AnomalyModule module;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    ValidationTestSupport t;
    String opToken;
    int seq;
    static final String ACC_A = "999900000001";   // reference payee list: TEST PAYEE ALPHA, TEST PAYEE BETA
    static final String ACC_B = "999900000002";   // no reference payees
    static final LocalDate START = LocalDate.of(2026, 1, 5);

    @BeforeEach
    void setUp() throws Exception {
        t = new ValidationTestSupport(mvc, mapper, users, cheques, extractions, confirmations, runs, results, audit, encoder, tx);
        t.seedUsers();
        try (Connection c = dataSource.getConnection()) {
            MockBankingTestDb.reset(c);
        }
        opToken = t.token("operator");
        seq = 0;
    }

    @AfterEach
    void tearDown() { t.clean(); }

    // ---- fixtures -----------------------------------------------------------------------------------------------
    private void confirmField(UUID id, String field, String action, String value) throws Exception {
        String body = value == null ? "{\"action\":\"%s\",\"expectedVersion\":0}".formatted(action) : "{\"action\":\"%s\",\"value\":\"%s\",\"expectedVersion\":0}".formatted(action, value);
        mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/" + field).header("Authorization", opToken).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
    }

    /** A validated cheque of {@code account}; amount, date and payee are confirmed only when the argument is non-null. A distinct file hash per cheque unless one is given. */
    private UUID cheque(String account, String amount, LocalDate date, String payee, String sha) throws Exception {
        seq++;
        String file = sha != null ? sha : String.format("%064x", 0xA000L + seq);
        UUID id = t.cheque(file, t.payload("1000" + seq, 0.97, "AXIS BANK", "UTIB0MOCK01", 0.98, account, "Test Payee Alpha", "2026-11-20", List.of()), true);
        confirmField(id, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null);
        mvc.perform(post("/api/v1/cheques/" + id + "/validation").header("Authorization", opToken)).andExpect(status().isOk());
        if (amount != null) confirmField(id, "AMOUNT", "CORRECT", amount);
        if (date != null) confirmField(id, "CHEQUE_DATE", "CORRECT", date.toString());
        if (payee != null) confirmField(id, "PAYEE_NAME", "CORRECT", payee);
        return id;
    }

    private static final String[] AMOUNTS = {"1000", "1020", "980", "1010", "990", "1005", "995", "1015", "985", "1000", "1010", "990"};

    /** 12 earlier cheques of the account: ~1000 each, one per week, two usual payees. */
    private void usualHistory(String account, double scale) throws Exception {
        for (int i = 0; i < 12; i++) cheque(account, String.valueOf(Double.parseDouble(AMOUNTS[i]) * scale), START.plusDays(7L * i), i % 2 == 0 ? "Payee One" : "Payee Two", null);
    }

    private ModuleResult run(UUID id) { return module.run(id, null); }

    /** Like cheque(), but the OCR payload READ an amount (never confirmed unless asked). */
    private UUID chequeWithOcrAmount(String account, String ocrAmount, String confirmedAmount) throws Exception {
        seq++;
        tools.jackson.databind.node.ObjectNode root = (tools.jackson.databind.node.ObjectNode) mapper.readTree(t.payload("1000" + seq, 0.97, "AXIS BANK", "UTIB0MOCK01", 0.98, account, "Test Payee Alpha", "2026-11-20", List.of()));
        tools.jackson.databind.node.ObjectNode f = (tools.jackson.databind.node.ObjectNode) root.get("fields").get("amountNumeric");
        f.put("value", ocrAmount);
        f.put("confidence", 0.8);
        f.put("status", "DETECTED");
        UUID id = t.cheque(String.format("%064x", 0xC000L + seq), mapper.writeValueAsString(root), true);
        confirmField(id, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null);
        mvc.perform(post("/api/v1/cheques/" + id + "/validation").header("Authorization", opToken)).andExpect(status().isOk());
        if (confirmedAmount != null) confirmField(id, "AMOUNT", "CORRECT", confirmedAmount);
        return id;
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<String, Object> meas(ModuleResult r, String detector) { return (java.util.Map<String, Object>) r.measurements().get(detector); }

    // ---- normal / unusual ---------------------------------------------------------------------------------------
    @Test
    void aUsualChequeIsWithinTheAccountsNormalRange_onEveryDetector() throws Exception {
        usualHistory(ACC_A, 1);
        UUID subject = cheque(ACC_A, "1005", START.plusDays(7L * 12), "Payee One", null);
        ModuleResult r = run(subject);
        assertThat(r.status()).isEqualTo(ModuleStatus.COMPLETED);
        assertThat(r.findings()).isEmpty();
        for (String d : List.of("A1", "A2", "A4", "A5")) {
            assertThat(meas(r, d)).as(d).containsEntry("assessed", true).containsEntry("result", "WITHIN_NORMAL_RANGE");
        }
        assertThat(r.limitations()).contains("UNUSUAL_IS_NOT_FRAUDULENT", "DETECTORS_NOT_EVALUATED_AGAINST_LABELLED_DATA");
    }

    @Test
    void anUnusualAmountAndANewPayeeAreIndicators_withTheirEvidence() throws Exception {
        usualHistory(ACC_B, 1);   // account B has no reference payee list: the payee comparison rests on history alone
        UUID subject = cheque(ACC_B, "5000", START.plusDays(7L * 12), "Brand New Person", null);
        ModuleResult r = run(subject);
        assertThat(r.status()).isEqualTo(ModuleStatus.COMPLETED);
        var byCode = r.findings().stream().collect(java.util.stream.Collectors.toMap(f -> f.code(), f -> f));
        assertThat(byCode).containsKeys("AMOUNT_HIGH_FOR_ACCOUNT", "AMOUNT_STEP_CHANGE", "NEW_PAYEE_FOR_ACCOUNT").doesNotContainKey("CHEQUE_FREQUENCY_BURST");
        assertThat(byCode.get("AMOUNT_HIGH_FOR_ACCOUNT").strength()).isEqualTo(Strength.MODERATE);
        assertThat(byCode.get("NEW_PAYEE_FOR_ACCOUNT").strength()).isEqualTo(Strength.WEAK);
        assertThat(r.findings()).allSatisfy(f -> {
            assertThat(f.tier()).isEqualTo(Tier.SUSPICIOUS_INDICATOR);
            assertThat(f.detail()).containsKey("comparedWith");
            assertThat(f.evidence()).isNotEmpty();
            assertThat(f.strength()).isNotEqualTo(Strength.STRONG);
        });
        assertThat(byCode.get("AMOUNT_HIGH_FOR_ACCOUNT").detail()).containsEntry("historyCount", 12).containsEntry("historyMedian", 1000.0);
    }

    @Test
    void aBurstOfChequesInOneWindowIsAnIndicatorAgainstTheAccountsOwnHabit() throws Exception {
        usualHistory(ACC_A, 1);
        LocalDate day = START.plusDays(7L * 20);
        for (int i = 0; i < 4; i++) cheque(ACC_A, "1000", day.minusDays(i % 3), "Payee One", null);    // four earlier cheques in the same week
        ModuleResult r = run(cheque(ACC_A, "1000", day, "Payee One", null));
        var burst = r.findings().stream().filter(f -> f.code().equals("CHEQUE_FREQUENCY_BURST")).findFirst().orElseThrow();
        assertThat(burst.strength()).isEqualTo(Strength.WEAK);
        assertThat(burst.detail()).containsEntry("chequesInWindowIncludingThis", 5).containsEntry("windowDays", 7);
    }

    @Test
    void aPayeeOnTheAccountsReferenceListIsNormalEvenWhenItWasNeverSeenBefore() throws Exception {
        usualHistory(ACC_A, 1);
        ModuleResult r = run(cheque(ACC_A, "1000", START.plusDays(7L * 12), "Test Payee Beta", null));   // on the mock reference list for account A
        assertThat(r.findings()).isEmpty();
        assertThat(meas(r, "A5")).containsEntry("because", "KNOWN_FROM_REFERENCE_LIST");
    }

    // ---- insufficient and missing data ---------------------------------------------------------------------------
    @Test
    void shortHistoryIsInconclusiveOnEveryDetector_andNoIndicatorIsInvented() throws Exception {
        for (int i = 0; i < 3; i++) cheque(ACC_A, "1000", START.plusDays(7L * i), "Payee One", null);
        ModuleResult r = run(cheque(ACC_A, "999999", START.plusDays(7L * 4), "Stranger", null));
        assertThat(r.status()).isEqualTo(ModuleStatus.INCONCLUSIVE);
        assertThat(r.reasonCode()).isEqualTo("NOTHING_ASSESSABLE");
        assertThat(r.findings()).extracting(f -> f.code()).containsExactlyInAnyOrder("INSUFFICIENT_AMOUNT_HISTORY", "INSUFFICIENT_RECENT_AMOUNTS", "INSUFFICIENT_DATE_HISTORY", "INSUFFICIENT_PAYEE_HISTORY");
        assertThat(r.findings()).allSatisfy(f -> assertThat(f.tier()).isEqualTo(Tier.INCONCLUSIVE));
    }

    @Test
    void unconfirmedInputsAreInconclusive_theOcrReadingIsNeverUsed() throws Exception {
        usualHistory(ACC_A, 1);
        // the OCR payload of this cheque reads an amount, date and payee, but the operator confirmed none of them
        UUID id = cheque(ACC_A, null, null, null, null);
        ModuleResult r = run(id);
        assertThat(r.status()).isEqualTo(ModuleStatus.INCONCLUSIVE);
        assertThat(r.findings()).extracting(f -> f.code()).containsExactlyInAnyOrder("AMOUNT_NOT_CONFIRMED", "CHEQUE_DATE_NOT_CONFIRMED", "PAYEE_NOT_CONFIRMED");
        assertThat(r.findings()).allSatisfy(f -> assertThat(f.tier()).isEqualTo(Tier.INCONCLUSIVE));
        // confirm only the amount: A1/A2 become assessable, A4/A5 stay inconclusive
        confirmField(id, "AMOUNT", "CORRECT", "1000");
        ModuleResult r2 = run(id);
        assertThat(r2.status()).isEqualTo(ModuleStatus.COMPLETED);
        assertThat(r2.findings()).extracting(f -> f.code()).containsExactlyInAnyOrder("CHEQUE_DATE_NOT_CONFIRMED", "PAYEE_NOT_CONFIRMED");
    }

    @Test
    void aChequeWithoutAnM5ResolvedAccountIsInconclusive() throws Exception {
        UUID id = t.cheque(String.format("%064x", 0xBEEFL), t.goodPayload(), true);      // never validated: no account
        confirmField(id, "AMOUNT", "CORRECT", "1000");
        ModuleResult r = run(id);
        assertThat(r.status()).isEqualTo(ModuleStatus.INCONCLUSIVE);
        assertThat(r.reasonCode()).isEqualTo("ACCOUNT_NOT_RESOLVED");
    }

    @Test
    void anOcrReadAmountThatNobodyConfirmedNeverEntersABaseline_orBecomesTheChequesOwnAmount() throws Exception {
        usualHistory(ACC_A, 1);
        for (int i = 0; i < 3; i++) chequeWithOcrAmount(ACC_A, "999999", null);       // OCR read a huge amount on three earlier cheques; none confirmed
        UUID subject = chequeWithOcrAmount(ACC_A, "5000", null);                       // the subject's own OCR reading is unusual, but unconfirmed
        ModuleResult r = run(subject);
        assertThat(r.findings()).extracting(f -> f.code()).contains("AMOUNT_NOT_CONFIRMED").doesNotContain("AMOUNT_HIGH_FOR_ACCOUNT", "AMOUNT_STEP_CHANGE");
        assertThat(meas(r, "A1")).containsEntry("assessed", false);
        confirmField(subject, "AMOUNT", "CORRECT", "1005");                            // once confirmed, only the confirmed value counts
        ModuleResult r2 = run(subject);
        assertThat(meas(r2, "A1")).containsEntry("assessed", true).containsEntry("historyCount", 12).containsEntry("result", "WITHIN_NORMAL_RANGE");
    }

    @Test
    void theSevenDayWindowEdgesOnRealRecords() throws Exception {
        usualHistory(ACC_A, 1);
        LocalDate day = START.plusDays(7L * 20);
        for (int i = 0; i < 4; i++) cheque(ACC_A, "1000", day.minusDays(7), "Payee One", null);       // one day outside the window
        ModuleResult outside = run(cheque(ACC_A, "1000", day, "Payee One", null));
        assertThat(meas(outside, "A4")).containsEntry("chequesInWindowIncludingThis", 1);
        assertThat(outside.findings()).extracting(f -> f.code()).doesNotContain("CHEQUE_FREQUENCY_BURST");
    }

    @Test
    void aChequeDatedExactlySixDaysEarlierIsInsideTheWindow() throws Exception {
        usualHistory(ACC_A, 1);
        LocalDate day = START.plusDays(7L * 20);
        for (int i = 0; i < 4; i++) cheque(ACC_A, "1000", day.minusDays(6), "Payee One", null);       // the first day of the window [day-6, day]
        ModuleResult inside = run(cheque(ACC_A, "1000", day, "Payee One", null));
        assertThat(meas(inside, "A4")).containsEntry("chequesInWindowIncludingThis", 5);
        assertThat(inside.findings()).extracting(f -> f.code()).contains("CHEQUE_FREQUENCY_BURST");
    }

    @Test
    void aRecordConfirmedAfterTheChequeIsNeverPartOfItsHistory_andTheChequeIsNeverItsOwnHistory() throws Exception {
        usualHistory(ACC_A, 1);
        UUID subject = cheque(ACC_A, "1005", START.plusDays(7L * 12), "Payee One", null);
        UUID later = cheque(ACC_A, "900000", START.plusDays(7L * 13), "Payee One", null);   // confirmed AFTER the subject: must not be counted
        ModuleResult r = run(subject);
        assertThat(meas(r, "A1")).containsEntry("historyCount", 12).containsEntry("historyHighest", 1020.0);
        assertThat(r.findings()).isEmpty();
        // and the later cheque, analysed itself, sees the subject (earlier) but never itself
        ModuleResult rl = run(later);
        assertThat(meas(rl, "A1")).containsEntry("historyCount", 13);
        assertThat(rl.findings()).extracting(f -> f.code()).contains("AMOUNT_HIGH_FOR_ACCOUNT");
    }

    @Test
    void indicatorsPointAtTheRecordsTheyWereComparedWith_andResultsStateTheBaselinePolicy() throws Exception {
        usualHistory(ACC_B, 1);
        UUID subject = cheque(ACC_B, "5000", START.plusDays(7L * 12), "Brand New Person", null);
        ModuleResult r = run(subject);
        var a1 = r.findings().stream().filter(f -> f.code().equals("AMOUNT_HIGH_FOR_ACCOUNT")).findFirst().orElseThrow();
        assertThat(a1.references()).hasSize(5).allSatisfy(ref -> {
            assertThat(ref.matchedOn()).isEqualTo("BASELINE_RECORD");
            assertThat(cheques.findById(UUID.fromString(ref.id()))).isPresent();     // real earlier records, ids only
            assertThat(ref.id()).isNotEqualTo(subject.toString());
        });
        var a2 = r.findings().stream().filter(f -> f.code().equals("AMOUNT_STEP_CHANGE")).findFirst().orElseThrow();
        assertThat(a2.references()).hasSize(5).allSatisfy(ref -> assertThat(ref.matchedOn()).isEqualTo("RECENT_RECORD"));
        assertThat(r.findings().stream().filter(f -> f.code().equals("NEW_PAYEE_FOR_ACCOUNT")).findFirst().orElseThrow().references()).isEmpty();   // no payee text exposed
        @SuppressWarnings("unchecked") java.util.Map<String, Object> policy = (java.util.Map<String, Object>) r.measurements().get("baselinePolicy");
        assertThat(policy).containsEntry("policy", "anomaly.eligibility.1").containsEntry("sameAccountOnly", true).containsEntry("operatorConfirmedValuesOnly", true);
        assertThat(meas(r, "A1")).containsKeys("baselineOldestConfirmedAt", "baselineNewestConfirmedAt", "historyCount", "historyMedian", "historyScale", "robustDeviation");
        assertThat(meas(r, "A1").get("baselineOldestConfirmedAt").toString()).isLessThanOrEqualTo(meas(r, "A1").get("baselineNewestConfirmedAt").toString());
    }

    // ---- same-account isolation ----------------------------------------------------------------------------------
    @Test
    void anotherAccountsHistoryIsNeverBorrowed() throws Exception {
        usualHistory(ACC_B, 500);                      // account B: a rich history around 500 000
        for (int i = 0; i < 3; i++) cheque(ACC_A, "1000", START.plusDays(7L * i), "Payee One", null);   // account A: too short
        ModuleResult r = run(cheque(ACC_A, "1000", START.plusDays(7L * 5), "Payee One", null));
        assertThat(r.findings()).extracting(f -> f.code()).contains("INSUFFICIENT_AMOUNT_HISTORY").doesNotContain("AMOUNT_LOW_FOR_ACCOUNT");
        assertThat(meas(r, "A1")).containsEntry("assessed", false).containsEntry("historyCount", 3);
    }

    @Test
    void anAccountsBaselineIsNotShiftedByAnotherAccountsExtremeHistory() throws Exception {
        usualHistory(ACC_B, 500);
        usualHistory(ACC_A, 1);
        ModuleResult r = run(cheque(ACC_A, "1005", START.plusDays(7L * 12), "Payee One", null));
        assertThat(r.findings()).isEmpty();
        assertThat(meas(r, "A1")).containsEntry("historyCount", 12).containsEntry("historyMedian", 1000.0);
    }

    // ---- historical eligibility ----------------------------------------------------------------------------------
    @Test
    void exactDuplicatesAndM5CriticalFailuresDoNotEnterTheBaseline() throws Exception {
        usualHistory(ACC_A, 1);
        String shared = String.format("%064x", 0xD00DL);
        cheque(ACC_A, "1000", START.plusDays(7L * 13), "Payee One", shared);               // first upload of a file: counts
        cheque(ACC_A, "90000", START.plusDays(7L * 14), "Payee One", shared);              // byte-identical later copy with an extreme amount: excluded
        UUID failed = cheque(ACC_A, "80000", START.plusDays(7L * 15), "Payee One", null);  // M5 critical failure: excluded
        jdbc.update("update validation_runs set critical_failure = true where cheque_id = ?", failed);
        UUID subject = cheque(ACC_A, "1005", START.plusDays(7L * 16), "Payee One", null);
        ModuleResult r = run(subject);
        assertThat(meas(r, "A1")).containsEntry("historyCount", 13).containsEntry("historyHighest", 1020.0);   // 12 + the one first-upload copy
        assertThat(r.findings()).isEmpty();
    }

    @Test
    void aCopyOfTheSubjectItselfIsNotUsedAsItsOwnBaseline() throws Exception {
        usualHistory(ACC_A, 1);
        String shared = String.format("%064x", 0xC0FFEEL);
        cheque(ACC_A, "7000", START.plusDays(7L * 12), "Payee One", shared);               // earlier upload of the same file, amount 7000
        UUID subject = cheque(ACC_A, "7000", START.plusDays(7L * 13), "Payee One", shared);
        ModuleResult r = run(subject);
        assertThat(meas(r, "A1")).containsEntry("historyCount", 12);
        assertThat(r.findings()).extracting(f -> f.code()).contains("AMOUNT_HIGH_FOR_ACCOUNT");  // still unusual: its own copy did not make 7000 look normal
    }

    // ---- the whole engine and API --------------------------------------------------------------------------------
    @Test
    void throughTheFraudApi_theIndicatorsAreStoredAndShown_noneIsHigh_theOperatorSeesOnlyANeutralStatus() throws Exception {
        usualHistory(ACC_B, 1);
        UUID subject = cheque(ACC_B, "5000", START.plusDays(7L * 12), "Brand New Person", null);
        String rev = t.token("reviewer");
        mvc.perform(post("/api/v1/cheques/" + subject + "/fraud-analysis").header("Authorization", rev)).andExpect(status().isAccepted());
        JsonNode run = null;
        for (int i = 0; i < 200; i++) {
            run = mapper.readTree(mvc.perform(get("/api/v1/cheques/" + subject + "/fraud-analysis").header("Authorization", rev)).andReturn().getResponse().getContentAsString());
            if (!"RUNNING".equals(run.get("status").asString())) break;
            Thread.sleep(50);
        }
        assertThat(run.get("status").asString()).isEqualTo("COMPLETED");
        JsonNode anomaly = null;
        for (JsonNode m : run.get("modules")) if (m.get("module").asString().equals("ANOMALY")) anomaly = m;
        assertThat(anomaly.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(run.get("modules")).hasSize(5);
        // the M6 modules stay disabled in this context
        for (JsonNode m : run.get("modules")) if (!m.get("module").asString().equals("ANOMALY")) assertThat(m.get("reasonCode").asString()).isEqualTo("MODULE_DISABLED");
        List<String> codes = new java.util.ArrayList<>();
        for (JsonNode f : run.get("findings")) {
            assertThat(f.get("module").asString()).isEqualTo("ANOMALY");
            assertThat(f.get("tier").asString()).isEqualTo("SUSPICIOUS_INDICATOR");
            assertThat(f.get("strength").asString()).isIn("WEAK", "MODERATE");
            codes.add(f.get("code").asString());
        }
        assertThat(codes).contains("AMOUNT_HIGH_FOR_ACCOUNT", "NEW_PAYEE_FOR_ACCOUNT");
        assertThat(run.get("reviewPriority").asString()).isEqualTo("ELEVATED");                      // one module: never HIGH
        String body = run.toString();
        assertThat(body).doesNotContain(ACC_B).doesNotContain("Brand New Person").doesNotContain("Payee One").doesNotContain("BRAND NEW");   // no account number or payee in the evidence
        assertThat(body.toLowerCase()).doesNotContain("\"probability").doesNotContain("\"score").doesNotContain("\"verdict").doesNotContain("\"decision").doesNotContain("\"confidence").doesNotContain("approved").doesNotContain("rejected");
        String op = t.token("operator");
        // role policy: an operator may VIEW fraud/anomaly findings (the same payload, which carries no account number or payee)
        String opView = mvc.perform(get("/api/v1/cheques/" + subject + "/fraud-analysis").header("Authorization", op)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(opView).doesNotContain(ACC_B).doesNotContain("Brand New Person").doesNotContain("Payee One");
        assertThat(mapper.readTree(mvc.perform(get("/api/v1/cheques/" + subject + "/fraud-referral").header("Authorization", op)).andReturn().getResponse().getContentAsString()).toString())
                .isEqualTo("{\"chequeId\":\"" + subject + "\",\"status\":\"REFERRED_FOR_REVIEW\"}");
        // audit: the run is recorded (append-only), without any amount, payee or account number
        var rows = audit.findAll().stream().filter(a -> a.getEntityId().equals(subject) && a.getAction().startsWith("FRAUD_ANALYSIS")).toList();
        assertThat(rows).extracting(a -> a.getAction()).contains("FRAUD_ANALYSIS_STARTED", "FRAUD_ANALYSIS_COMPLETED");
        String completed = rows.stream().filter(a -> a.getAction().equals("FRAUD_ANALYSIS_COMPLETED")).findFirst().orElseThrow().getNewValue();
        assertThat(completed).contains("ANOMALY").contains("COMPLETED").contains("ELEVATED").doesNotContain("5000").doesNotContain(ACC_B).doesNotContain("Brand New");
        long auditBefore = audit.count();
        String admin = t.token("admin");
        mvc.perform(get("/api/v1/cheques/" + subject + "/fraud-analysis").header("Authorization", admin)).andExpect(status().isOk());      // ADMIN may view too (monitoring); it cannot run an analysis
        assertThat(audit.count()).isGreaterThanOrEqualTo(auditBefore);        // viewing evidence is itself audited; nothing is ever removed or rewritten
        assertThat(audit.findAll().stream().filter(a -> a.getEntityId().equals(subject) && a.getAction().equals("FRAUD_EVIDENCE_VIEWED")).count()).isGreaterThanOrEqualTo(1);
        // M5 and the confirmations are untouched by the analysis
        assertThat(cheques.findById(subject).orElseThrow().getStatus()).isEqualTo("OCR_COMPLETED");
        assertThat(confirmations.findByChequeIdAndFieldOrderByVersionDesc(subject, "AMOUNT")).hasSize(1);
    }
}
