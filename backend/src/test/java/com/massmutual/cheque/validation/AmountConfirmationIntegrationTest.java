package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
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
import tools.jackson.databind.node.ObjectNode;

/**
 * M7 Stage 1: AMOUNT as an operator-confirmable field. Generic numeric values and the invented/mock test records only (no cheque image, no IDRBT).
 * The central guarantees: the OCR reading is never altered or silently promoted, input is parsed strictly, the version/conflict and append-only
 * history rules are the existing ones, amount values never reach audit rows or logs, and M5 validation/staleness behave exactly as before.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "app.banking.provider=mock")
@Import(TestClockConfig.class)
class AmountConfirmationIntegrationTest {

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
    @Autowired ConfirmationService confirmationService;

    ValidationTestSupport t;
    ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() throws Exception {
        t = new ValidationTestSupport(mvc, mapper, users, cheques, extractions, confirmations, runs, results, audit, encoder, tx);
        t.seedUsers();
        try (Connection c = dataSource.getConnection()) {
            MockBankingTestDb.reset(c);
        }
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
        t.clean();
    }

    // ---- helpers ------------------------------------------------------------------------------------------------
    /** The standard good payload with the amount reading replaced (null = amount not found). */
    private String payloadWithAmount(String amount, Double confidence) throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        ObjectNode f = (ObjectNode) root.get("fields").get("amountNumeric");
        if (amount == null) return mapper.writeValueAsString(root);
        f.put("value", amount);
        f.put("confidence", confidence);
        f.put("status", "DETECTED");
        return mapper.writeValueAsString(root);
    }

    private UUID chequeWithAmount(char sha, String amount) throws Exception {
        return t.cheque(ValidationTestSupport.sha(sha), payloadWithAmount(amount, 0.8), true);
    }

    private ResultActions confirm(UUID id, String field, String action, String value, int version, String role) throws Exception {
        String body = value == null
                ? "{\"action\":\"%s\",\"expectedVersion\":%d}".formatted(action, version)
                : "{\"action\":\"%s\",\"value\":\"%s\",\"expectedVersion\":%d}".formatted(action, value, version);
        return mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/" + field).header("Authorization", t.token(role))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions getJson(String path, String role) throws Exception {
        return mvc.perform(get(path).header("Authorization", t.token(role)));
    }

    private JsonNode json(ResultActions a) throws Exception {
        return mapper.readTree(a.andReturn().getResponse().getContentAsString());
    }

    private List<ChequeFieldConfirmation> amountRows(UUID id) {
        return confirmations.findByChequeIdAndFieldOrderByVersionDesc(id, "AMOUNT");
    }

    // ---- listing and no silent promotion ------------------------------------------------------------------------
    @Test
    void amountIsListedButNeverConfirmedBySimplyViewing() throws Exception {
        UUID id = chequeWithAmount('a', "1500");
        JsonNode r = json(getJson("/api/v1/cheques/" + id + "/confirmations", "operator").andExpect(status().isOk()));
        assertThat(r.get("fields")).hasSize(10);
        JsonNode amount = null;
        for (JsonNode f : r.get("fields")) if (f.get("field").asString().equals("AMOUNT")) amount = f;
        assertThat(amount).isNotNull();
        assertThat(amount.get("ocr").get("value").asString()).isEqualTo("1500");
        assertThat(amount.get("current").isNull()).isTrue();          // the OCR reading is shown, not promoted
        getJson("/api/v1/cheques/" + id + "/confirmations", "admin").andExpect(status().isOk());
        assertThat(amountRows(id)).isEmpty();                          // viewing created nothing
    }

    // ---- valid confirmation -------------------------------------------------------------------------------------
    @Test
    void confirmAsReadStoresTheCanonicalOcrAmountAndKeepsTheOriginalSnapshot() throws Exception {
        UUID id = chequeWithAmount('b', "1500.5");
        confirm(id, "AMOUNT", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk())
                .andExpect(jsonPath("$.current.status").value("CONFIRMED_AS_READ"))
                .andExpect(jsonPath("$.current.value").value("1500.50"))     // canonical, exactly two decimals
                .andExpect(jsonPath("$.ocr.value").value("1500.5"));          // the OCR reading is unchanged
        ChequeFieldConfirmation row = amountRows(id).get(0);
        assertThat(row.getOcrValue()).isEqualTo("1500.5");
        assertThat(row.getConfirmedValue()).isEqualTo("1500.50");
        assertThat(row.getOcrConfidence()).isEqualTo(0.8);
        assertThat(row.getOcrVerification()).isEqualTo("UNVERIFIED_HEURISTIC");
    }

    @Test
    void clientValueIsIgnoredOnConfirmAsRead() throws Exception {
        UUID id = chequeWithAmount('c', "1500");
        confirm(id, "AMOUNT", "CONFIRM_AS_READ", "9999", 0, "operator").andExpect(status().isOk()).andExpect(jsonPath("$.current.value").value("1500.00"));
    }

    @Test
    void correctAcceptsPlainDecimalsAndCanonicalisesThem() throws Exception {
        UUID id = chequeWithAmount('d', "1500");
        confirm(id, "AMOUNT", "CORRECT", " 2500.5 ", 0, "operator").andExpect(status().isOk()).andExpect(jsonPath("$.current.value").value("2500.50"));
        confirm(id, "AMOUNT", "CORRECT", "0150", 1, "operator").andExpect(status().isOk()).andExpect(jsonPath("$.current.value").value("150.00"));
        confirm(id, "AMOUNT", "CORRECT", "999999999.99", 2, "operator").andExpect(status().isOk()).andExpect(jsonPath("$.current.value").value("999999999.99"));
    }

    // ---- strict parsing -----------------------------------------------------------------------------------------
    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "00", "-5", "-0.01", "+5", "1,500", "1,500.00", "1e3", "1E3", "1.5e2", "12.345", "1500.", ".5", "abc", "1 500",
            "NaN", "Infinity", "0x10", "1000000000", "1000000000.00", "1000000000.01", "9999999999.99", "10000000000", "999999999.991", "99999999999999", "١٥٠٠", "$100", "100/-"})
    void invalidAmountsAreRejectedAndStoreNothing(String bad) throws Exception {
        UUID id = chequeWithAmount('e', "1500");
        ResultActions r = confirm(id, "AMOUNT", "CORRECT", bad, 0, "operator").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("CONFIRMATION_VALUE_INVALID"));
        if (bad.length() >= 4) r.andExpect(content().string(not(containsString(bad))));   // the value is never echoed
        assertThat(amountRows(id)).isEmpty();
    }

    @Test
    void emptyAndBlankCorrectionsAreRejected() throws Exception {
        UUID id = chequeWithAmount('f', "1500");
        for (String v : new String[] {"", "   "}) {
            confirm(id, "AMOUNT", "CORRECT", v, 0, "operator").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("CONFIRMATION_VALUE_INVALID"));
        }
        mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/AMOUNT").header("Authorization", t.token("operator")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"CORRECT\",\"expectedVersion\":0}")).andExpect(status().isBadRequest());
        assertThat(amountRows(id)).isEmpty();
    }

    @Test
    void anOcrAmountThatFailsTheSamePolicyIsRejectedNotSilentlyAccepted() throws Exception {
        UUID id = chequeWithAmount('g', "0");
        confirm(id, "AMOUNT", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("CONFIRMATION_VALUE_INVALID"));
        assertThat(amountRows(id)).isEmpty();
    }

    @Test
    void theMaximumIsConfigurable() throws Exception {
        UUID id = chequeWithAmount('h', "1500");
        Object original = ReflectionTestUtils.getField(confirmationService, "maxAmount");
        try {
            ReflectionTestUtils.setField(confirmationService, "maxAmount", new BigDecimal("1000.00"));
            confirm(id, "AMOUNT", "CORRECT", "1000.01", 0, "operator").andExpect(status().isBadRequest());
            confirm(id, "AMOUNT", "CORRECT", "1000.00", 0, "operator").andExpect(status().isOk());
        } finally {
            ReflectionTestUtils.setField(confirmationService, "maxAmount", original);
        }
        assertThat(original).isEqualTo(new BigDecimal("999999999.99"));   // the shipped default
    }

    // ---- missing OCR amount ------------------------------------------------------------------------------------
    @Test
    void whenOcrFoundNoAmountConfirmAsReadIsRefusedButCorrectAndUnreadableWork() throws Exception {
        UUID id = chequeWithAmount('i', null);
        confirm(id, "AMOUNT", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("NO_OCR_VALUE_TO_CONFIRM"));
        assertThat(amountRows(id)).isEmpty();
        confirm(id, "AMOUNT", "CORRECT", "700", 0, "operator").andExpect(status().isOk()).andExpect(jsonPath("$.current.value").value("700.00")).andExpect(jsonPath("$.ocr.value").doesNotExist());
        confirm(id, "AMOUNT", "MARK_UNREADABLE", null, 1, "operator").andExpect(status().isOk()).andExpect(jsonPath("$.current.status").value("MARKED_UNREADABLE")).andExpect(jsonPath("$.current.value").doesNotExist());
    }

    // ---- versions, conflicts, history ---------------------------------------------------------------------------
    @Test
    void reconfirmationAppendsVersionsAndConflictsAreDetected() throws Exception {
        UUID id = chequeWithAmount('j', "1500");
        confirm(id, "AMOUNT", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk()).andExpect(jsonPath("$.current.version").value(1));
        confirm(id, "AMOUNT", "CORRECT", "1600", 0, "operator").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("CONFIRMATION_CONFLICT")); // stale
        confirm(id, "AMOUNT", "CORRECT", "1600", 1, "operator").andExpect(status().isOk()).andExpect(jsonPath("$.current.version").value(2));
        confirm(id, "AMOUNT", "CORRECT", "1700", 1, "operator").andExpect(status().isConflict());                                                                 // stale again
        List<ChequeFieldConfirmation> rows = amountRows(id);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).getVersion()).isEqualTo(2);
        assertThat(rows.get(0).isCurrent()).isTrue();
        assertThat(rows.get(1).isCurrent()).isFalse();
        assertThat(rows.get(1).getConfirmedValue()).isEqualTo("1500.00");   // the earlier version is kept, not overwritten
        assertThat(rows.get(1).getOcrValue()).isEqualTo("1500");            // both versions carry the unchanged OCR snapshot
        assertThat(rows.get(0).getOcrValue()).isEqualTo("1500");
        JsonNode h = json(getJson("/api/v1/cheques/" + id + "/confirmations/AMOUNT/history", "reviewer").andExpect(status().isOk()));
        assertThat(h).hasSize(2);
        assertThat(h.get(1).get("confirmedValue").asString()).isEqualTo("1500.00");
    }

    // ---- permissions --------------------------------------------------------------------------------------------
    @Test
    void permissionsOnlyOperatorWritesAdminAndReviewerAreReadOnlyAnonymousIsRefused() throws Exception {
        UUID id = chequeWithAmount('k', "1500");
        confirm(id, "AMOUNT", "CONFIRM_AS_READ", null, 0, "reviewer").andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/AMOUNT").contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"CONFIRM_AS_READ\",\"expectedVersion\":0}")).andExpect(status().isUnauthorized());
        assertThat(amountRows(id)).isEmpty();
        confirm(id, "AMOUNT", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
        confirm(id, "AMOUNT", "CORRECT", "1501", 1, "admin").andExpect(status().isForbidden()); // role separation: an administrator cannot confirm or correct
        assertThat(amountRows(id)).hasSize(1);
        getJson("/api/v1/cheques/" + id + "/confirmations", "reviewer").andExpect(status().isOk());                    // read-only is allowed
        getJson("/api/v1/cheques/" + id + "/confirmations/AMOUNT/history", "operator").andExpect(status().isForbidden()); // unchanged M5 rule
        confirm(id, "UNKNOWN_FIELD", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isBadRequest());
    }

    // ---- OCR unchanged, audit, logs -----------------------------------------------------------------------------
    @Test
    void ocrRecordAndChequeAreUntouched_auditCarriesNoAmount_logsCarryNoAmount() throws Exception {
        String distinctive = "7351.25";
        UUID id = t.cheque(ValidationTestSupport.sha('l'), payloadWithAmount("7351.25", 0.8), true);
        String payloadBefore = extractions.findByChequeId(id).orElseThrow().getPayload();
        String statusBefore = cheques.findById(id).orElseThrow().getStatus();
        confirm(id, "AMOUNT", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
        confirm(id, "AMOUNT", "CORRECT", "7351.50", 1, "operator").andExpect(status().isOk());
        confirm(id, "AMOUNT", "MARK_UNREADABLE", null, 2, "operator").andExpect(status().isOk());
        assertThat(extractions.findByChequeId(id).orElseThrow().getPayload()).isEqualTo(payloadBefore);
        assertThat(cheques.findById(id).orElseThrow().getStatus()).isEqualTo(statusBefore);

        List<AuditLog> amountAudits = audit.findAll().stream().filter(a -> a.getEntityId().equals(id) && a.getNewValue() != null && a.getNewValue().contains("AMOUNT")).toList();
        assertThat(amountAudits).extracting(AuditLog::getAction).containsExactlyInAnyOrder("FIELD_CONFIRMED", "FIELD_CORRECTED", "FIELD_MARKED_UNREADABLE");
        assertThat(amountAudits).allSatisfy(a -> assertThat(a.getNewValue()).doesNotContain("7351").doesNotContain(".50").contains("\"field\":\"AMOUNT\""));
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).noneMatch(m -> m.contains(distinctive) || m.contains("7351.50"));
    }

    // ---- M5 behaviour unchanged ---------------------------------------------------------------------------------
    @Test
    void confirmingAnAmountDoesNotMakeM5ValidationStaleOrChangeItsResults() throws Exception {
        UUID id = t.cheque(ValidationTestSupport.sha('m'), payloadWithAmount("1500", 0.8), true);
        for (String f : new String[] {"ACCOUNT_NUMBER", "PAYEE_NAME", "CHEQUE_DATE"}) confirm(id, f, "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
        mvc.perform(post("/api/v1/cheques/" + id + "/validation").header("Authorization", t.token("operator"))).andExpect(status().isOk());
        JsonNode before = json(getJson("/api/v1/cheques/" + id + "/validation", "reviewer").andExpect(jsonPath("$.stale").value(false)));

        confirm(id, "AMOUNT", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
        confirm(id, "AMOUNT", "CORRECT", "1600", 1, "operator").andExpect(status().isOk());

        JsonNode after = json(getJson("/api/v1/cheques/" + id + "/validation", "reviewer").andExpect(jsonPath("$.stale").value(false)));
        assertThat(after.get("runNumber")).isEqualTo(before.get("runNumber"));
        assertThat(after.get("results")).isEqualTo(before.get("results"));
        assertThat(after.get("overall")).isEqualTo(before.get("overall"));
        String snapshot = runs.findByChequeIdOrderByRunNumberDesc(id).get(0).getInputsSnapshot();
        assertThat(snapshot).doesNotContain("AMOUNT");                       // run snapshots keep the M5 shape

        // sanity: the staleness check still works for a field the rules DO use
        confirm(id, "PAYEE_NAME", "CORRECT", "Another Payee", 1, "operator").andExpect(status().isOk());
        getJson("/api/v1/cheques/" + id + "/validation", "reviewer").andExpect(jsonPath("$.stale").value(true));
        assertThat(ConfirmField.RULE_INPUTS).containsExactly(ConfirmField.ACCOUNT_NUMBER, ConfirmField.PAYEE_NAME, ConfirmField.CHEQUE_DATE, ConfirmField.EXPECTED_PAYEE);
    }
}
