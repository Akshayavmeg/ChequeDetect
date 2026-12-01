package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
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
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import com.massmutual.cheque.validation.banking.MockBankingTestDb;
import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** M5 confirmation + validation through the real security chain, JPA persistence and the mock provider (real V7 seed on H2). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "app.banking.provider=mock")
@Import(TestClockConfig.class)
class ValidationIntegrationTest {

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
    @Autowired ValidationService validationService;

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
    private ResultActions confirm(UUID id, String field, String action, String value, int version, String role) throws Exception {
        String body = value == null
                ? "{\"action\":\"%s\",\"expectedVersion\":%d}".formatted(action, version)
                : "{\"action\":\"%s\",\"value\":\"%s\",\"expectedVersion\":%d}".formatted(action, value, version);
        return mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/" + field).header("Authorization", t.token(role))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions validate(UUID id, String role) throws Exception {
        return mvc.perform(post("/api/v1/cheques/" + id + "/validation").header("Authorization", t.token(role)));
    }

    private ResultActions getJson(String path, String role) throws Exception {
        return mvc.perform(get(path).header("Authorization", t.token(role)));
    }

    private JsonNode body(ResultActions a) throws Exception {
        return mapper.readTree(a.andReturn().getResponse().getContentAsString());
    }

    private static JsonNode rule(JsonNode run, String name) {
        for (JsonNode r : run.get("results")) if (r.get("rule").asString().equals(name)) return r;
        throw new AssertionError("no rule " + name);
    }

    private UUID okCheque(char sha) { return t.cheque(ValidationTestSupport.sha(sha), t.goodPayload(), true); }

    private void confirmAll(UUID id) throws Exception {
        confirm(id, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
        confirm(id, "PAYEE_NAME", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
        confirm(id, "CHEQUE_DATE", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
    }

    // ---- confirmation ---------------------------------------------------------------------------------------------
    @Test
    void confirmAsReadCopiesTheServerSideOcrValue_andClientValuesAreIgnored() throws Exception {
        UUID id = okCheque('a');
        confirm(id, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", "111111111", 0, "operator").andExpect(status().isOk())
                .andExpect(jsonPath("$.current.version").value(1))
                .andExpect(jsonPath("$.current.status").value("CONFIRMED_AS_READ"))
                .andExpect(jsonPath("$.current.value").value("999900000001")) // the OCR value, not the client's
                .andExpect(jsonPath("$.ocr.value").value("999900000001"))
                .andExpect(jsonPath("$.current.confirmedBy").value("operator.demo"));
    }

    @Test
    void historyIsAppendOnly_andKeepsTheOriginalOcrSnapshot() throws Exception {
        UUID id = okCheque('a');
        confirm(id, "PAYEE_NAME", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
        confirm(id, "PAYEE_NAME", "CORRECT", "Test Payee Beta", 1, "operator").andExpect(jsonPath("$.current.version").value(2));
        confirm(id, "PAYEE_NAME", "MARK_UNREADABLE", null, 2, "operator").andExpect(jsonPath("$.current.version").value(3)).andExpect(jsonPath("$.current.value").doesNotExist());

        JsonNode h = body(getJson("/api/v1/cheques/" + id + "/confirmations/PAYEE_NAME/history", "reviewer").andExpect(status().isOk()));
        assertThat(h).hasSize(3);
        assertThat(h.get(0).get("version").asInt()).isEqualTo(3);
        assertThat(h.get(0).get("current").asBoolean()).isTrue();
        assertThat(h.get(1).get("current").asBoolean()).isFalse();
        for (JsonNode e : h) assertThat(e.get("ocr").get("value").asString()).isEqualTo("Test Payee Alpha"); // original preserved on every version
        assertThat(confirmations.findByChequeIdAndCurrentTrue(id)).hasSize(1);
    }

    @Test
    void staleVersionIsAConflict() throws Exception {
        UUID id = okCheque('a');
        confirm(id, "CHEQUE_DATE", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
        confirm(id, "CHEQUE_DATE", "CORRECT", "2026-11-21", 0, "operator").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("CONFIRMATION_CONFLICT"));
        assertThat(confirmations.findByChequeIdAndFieldOrderByVersionDesc(id, "CHEQUE_DATE")).hasSize(1);
    }

    @Test
    void invalidValuesAreRejectedWithoutEchoingThem() throws Exception {
        UUID id = okCheque('a');
        confirm(id, "ACCOUNT_NUMBER", "CORRECT", "12ab", 0, "operator").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("CONFIRMATION_VALUE_INVALID")).andExpect(content().string(not(containsString("12ab"))));
        confirm(id, "CHEQUE_DATE", "CORRECT", "2030-01-01", 0, "operator").andExpect(status().isBadRequest());   // more than a year ahead
        confirm(id, "CHEQUE_DATE", "CORRECT", "2001-01-01", 0, "operator").andExpect(status().isBadRequest());   // more than 20 years back
        confirm(id, "CHEQUE_DATE", "CORRECT", "2026-02-30", 0, "operator").andExpect(status().isBadRequest());   // not a real date
        confirm(id, "PAYEE_NAME", "CORRECT", "R2D2", 0, "operator").andExpect(status().isBadRequest());
        confirm(id, "PAYEE_NAME", "CORRECT", " ", 0, "operator").andExpect(status().isBadRequest());
        confirm(id, "PAYEE_NAME", "DELETE", null, 0, "operator").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("CONFIRMATION_ACTION_INVALID"));
        mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/NOPE").header("Authorization", t.token("operator")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"CORRECT\",\"value\":\"x\",\"expectedVersion\":0}")).andExpect(status().isBadRequest());
        assertThat(confirmations.count()).isZero();
    }

    @Test
    void confirmAsReadNeedsAnOcrReading() throws Exception {
        UUID id = t.cheque(ValidationTestSupport.sha('b'), t.payload("100001", 0.97, "AXIS BANK", "UTIB0MOCK01", 0.98, null, null, null, List.of()), true);
        confirm(id, "PAYEE_NAME", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("NO_OCR_VALUE_TO_CONFIRM"));
        confirm(id, "EXPECTED_PAYEE", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("NO_OCR_VALUE_TO_CONFIRM"));
        confirm(id, "PAYEE_NAME", "CORRECT", "Typed By Operator", 0, "operator").andExpect(status().isOk()) // the operator can still supply a value
                .andExpect(jsonPath("$.current.status").value("CORRECTED")).andExpect(jsonPath("$.ocr.value").doesNotExist());
    }

    @Test
    void permissions() throws Exception {
        UUID id = okCheque('a');
        confirm(id, "CHEQUE_DATE", "CONFIRM_AS_READ", null, 0, "reviewer").andExpect(status().isForbidden());
        confirm(id, "CHEQUE_DATE", "CONFIRM_AS_READ", null, 0, "admin").andExpect(status().isForbidden()); // role separation: only an operator confirms or corrects
        mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/CHEQUE_DATE").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/cheques/" + id + "/confirmations")).andExpect(status().isUnauthorized());
        getJson("/api/v1/cheques/" + id + "/confirmations", "reviewer").andExpect(status().isOk());
        getJson("/api/v1/cheques/" + id + "/confirmations/CHEQUE_DATE/history", "reviewer").andExpect(status().isOk());
        getJson("/api/v1/cheques/" + id + "/confirmations/CHEQUE_DATE/history", "admin").andExpect(status().isOk());
        getJson("/api/v1/cheques/" + id + "/confirmations/CHEQUE_DATE/history", "operator").andExpect(status().isForbidden());
        assertThat(confirmations.count()).isZero();
    }

    @Test
    void ocrMustBeCompletedFirst() throws Exception {
        UUID id = t.cheque(ValidationTestSupport.sha('c'), null, false);
        confirm(id, "CHEQUE_DATE", "CORRECT", "2026-11-20", 0, "operator").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("OCR_NOT_COMPLETED"));
        getJson("/api/v1/cheques/" + id + "/confirmations", "operator").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("OCR_NOT_COMPLETED"));
        validate(id, "operator").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("OCR_NOT_COMPLETED"));
        getJson("/api/v1/cheques/" + id + "/validation", "operator").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NOT_RUN"));
        assertThat(runs.count()).isZero();
    }

    @Test
    void unknownChequeIs404() throws Exception {
        validate(UUID.randomUUID(), "operator").andExpect(status().isNotFound());
        getJson("/api/v1/cheques/" + UUID.randomUUID() + "/validation", "admin").andExpect(status().isNotFound());
    }

    @Test
    void accountSuggestionIsMaskedAndOnlyUntilConfirmed() throws Exception {
        UUID id = okCheque('a');
        JsonNode before = body(getJson("/api/v1/cheques/" + id + "/confirmations", "operator").andExpect(status().isOk()));
        JsonNode acct = null;
        for (JsonNode f : before.get("fields")) if (f.get("field").asString().equals("ACCOUNT_NUMBER")) acct = f;
        assertThat(acct.get("suggestion").get("maskedAccount").asString()).isEqualTo("********0001");
        assertThat(before.toString()).doesNotContain("\"suggestion\":{\"maskedAccount\":\"999900000001"); // never the full number in the hint
        confirm(id, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null, 0, "operator").andExpect(jsonPath("$.suggestion").doesNotExist());
    }

    // ---- validation -----------------------------------------------------------------------------------------------
    @Test
    void validationRunPermissionsAndShape() throws Exception {
        UUID id = okCheque('a');
        validate(id, "reviewer").andExpect(status().isForbidden());
        validate(id, "admin").andExpect(status().isForbidden()); // role separation
        mvc.perform(post("/api/v1/cheques/" + id + "/validation")).andExpect(status().isUnauthorized());
        assertThat(runs.count()).isZero();

        ResultActions ok = validate(id, "operator").andExpect(status().isOk());
        JsonNode run = body(ok);
        assertThat(run.get("runNumber").asInt()).isEqualTo(1);
        assertThat(run.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(run.get("bankingSource").asString()).isEqualTo("MOCK");
        assertThat(run.get("criticalFailure").asBoolean()).isFalse();
        assertThat(run.get("rulesVersion").asString()).isEqualTo("m5.final");
        assertThat(run.get("results")).hasSize(6);
        // nothing confirmed yet: account-dependent rules are INCONCLUSIVE, never FAIL
        assertThat(rule(run, "ACCOUNT_STATUS").get("outcome").asString()).isEqualTo("INCONCLUSIVE");
        assertThat(rule(run, "CHEQUE_SERIES").get("outcome").asString()).isEqualTo("INCONCLUSIVE");
        assertThat(rule(run, "CHEQUE_DATE").get("outcome").asString()).isEqualTo("INCONCLUSIVE");
        assertThat(rule(run, "PAYEE_MATCH").get("outcome").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(rule(run, "IFSC_BANK").get("outcome").asString()).isEqualTo("PASS");
        for (JsonNode r : run.get("results")) assertThat(r.get("outcome").asString()).isNotEqualTo("FAIL");
        // contract: no decision-like wording anywhere
        assertThat(run.toString().toLowerCase()).doesNotContain("decision", "approved", "rejected", "fraud", "\"risk");
        // cheques.status is untouched by validation
        assertThat(cheques.findById(id).orElseThrow().getStatus()).isEqualTo("OCR_COMPLETED");
        getJson("/api/v1/cheques/" + id + "/ocr", "reviewer").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OCR_COMPLETED"));
        // any role can read the latest run
        getJson("/api/v1/cheques/" + id + "/validation", "reviewer").andExpect(status().isOk()).andExpect(jsonPath("$.runNumber").value(1)).andExpect(jsonPath("$.stale").value(false));
    }

    @Test
    void confirmedFieldsDriveThePassAndFailResults() throws Exception {
        UUID id = okCheque('a');
        confirmAll(id);
        JsonNode run = body(validate(id, "operator").andExpect(status().isOk()));
        assertThat(rule(run, "ACCOUNT_STATUS").get("outcome").asString()).isEqualTo("PASS");
        assertThat(rule(run, "CHEQUE_SERIES").get("outcome").asString()).isEqualTo("PASS");
        assertThat(rule(run, "CHEQUE_DATE").get("outcome").asString()).isEqualTo("PASS");
        assertThat(rule(run, "CHEQUE_DATE").get("policy").get("status").asString()).isEqualTo("DEVELOPMENT_ASSUMPTION");
        assertThat(rule(run, "DUPLICATE").get("outcome").asString()).isEqualTo("PASS");
        assertThat(rule(run, "ACCOUNT_STATUS").get("evidence").get(0).get("source").asString()).isEqualTo("OPERATOR_CONFIRMED");
        // an expired confirmed date is an ordinary WARNING FAIL
        confirm(id, "CHEQUE_DATE", "CORRECT", "2026-01-05", 1, "operator").andExpect(status().isOk());
        JsonNode second = body(validate(id, "operator"));
        assertThat(rule(second, "CHEQUE_DATE").get("outcome").asString()).isEqualTo("FAIL");
        assertThat(rule(second, "CHEQUE_DATE").get("severity").asString()).isEqualTo("WARNING");
        assertThat(second.get("criticalFailure").asBoolean()).isFalse();
        assertThat(second.get("overall").asString()).isEqualTo("NEEDS_REVIEW");
    }

    @Test
    void closedAndFrozenMockAccounts() throws Exception {
        UUID id = okCheque('a');
        confirm(id, "ACCOUNT_NUMBER", "CORRECT", "999900000005", 0, "operator").andExpect(status().isOk());
        JsonNode closed = body(validate(id, "operator"));
        assertThat(rule(closed, "ACCOUNT_STATUS").get("codes").get(0).asString()).isEqualTo("ACCOUNT_CLOSED");
        confirm(id, "ACCOUNT_NUMBER", "CORRECT", "999900000006", 1, "operator").andExpect(status().isOk());
        assertThat(rule(body(validate(id, "operator")), "ACCOUNT_STATUS").get("codes").get(0).asString()).isEqualTo("ACCOUNT_FROZEN");
        confirm(id, "ACCOUNT_NUMBER", "CORRECT", "999900000099", 2, "operator").andExpect(status().isOk());
        assertThat(rule(body(validate(id, "operator")), "ACCOUNT_STATUS").get("codes").get(0).asString()).isEqualTo("ACCOUNT_NOT_FOUND");
    }

    @Test
    void aConfirmationChangeMarksTheLastRunStaleUntilRevalidated() throws Exception {
        UUID id = okCheque('a');
        validate(id, "operator").andExpect(status().isOk());
        getJson("/api/v1/cheques/" + id + "/validation", "operator").andExpect(jsonPath("$.stale").value(false));
        confirm(id, "PAYEE_NAME", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
        getJson("/api/v1/cheques/" + id + "/validation", "operator").andExpect(jsonPath("$.stale").value(true));
        validate(id, "operator").andExpect(jsonPath("$.runNumber").value(2)).andExpect(jsonPath("$.stale").value(false));
        getJson("/api/v1/cheques/" + id + "/validation", "operator").andExpect(jsonPath("$.stale").value(false));

        getJson("/api/v1/cheques/" + id + "/validation/history", "operator").andExpect(status().isForbidden());
        JsonNode h = body(getJson("/api/v1/cheques/" + id + "/validation/history", "reviewer").andExpect(status().isOk()));
        assertThat(h).hasSize(2);
        assertThat(h.get(0).get("runNumber").asInt()).isEqualTo(2); // newest first, history preserved
        assertThat(h.get(1).get("runNumber").asInt()).isEqualTo(1);
        assertThat(cheques.findById(id).orElseThrow().getStatus()).isEqualTo("OCR_COMPLETED");
    }

    @Test
    void unconfirmedPayeeAlongsideAConfirmedFileDuplicate_S1_endToEnd() throws Exception {
        UUID first = t.cheque(ValidationTestSupport.sha('d'), t.goodPayload(), true);
        UUID second = t.cheque(ValidationTestSupport.sha('d'), t.goodPayload(), true); // same file bytes (same SHA-256)
        confirm(second, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null, 0, "operator");
        confirm(second, "EXPECTED_PAYEE", "CORRECT", "Test Payee Alpha", 0, "operator").andExpect(status().isOk());
        JsonNode run = body(validate(second, "operator").andExpect(status().isOk()));
        JsonNode dup = rule(run, "DUPLICATE");
        assertThat(dup.get("outcome").asString()).isEqualTo("FAIL");
        assertThat(dup.get("severity").asString()).isEqualTo("WARNING");
        assertThat(dup.get("codes").toString()).contains("DUPLICATE_FILE_SHA256");
        assertThat(dup.get("references").get(0).get("id").asString()).isEqualTo(first.toString());
        assertThat(dup.get("references").get(0).get("matchedOn").asString()).isEqualTo("FILE_SHA256");
        assertThat(rule(run, "PAYEE_MATCH").get("outcome").asString()).isEqualTo("INCONCLUSIVE");
        assertThat(rule(run, "ACCOUNT_STATUS").get("outcome").asString()).isEqualTo("PASS");
        assertThat(run.get("criticalFailure").asBoolean()).isFalse();
        assertThat(run.get("overall").asString()).isEqualTo("NEEDS_REVIEW");
    }

    @Test
    void chequeReferenceDuplicateAcrossCheques_andNeverMatchesItself() throws Exception {
        UUID one = t.cheque(ValidationTestSupport.sha('e'), t.goodPayload(), true);
        UUID two = t.cheque(ValidationTestSupport.sha('f'), t.goodPayload(), true); // different file, same bank+account+number
        confirm(one, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
        confirm(two, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());

        JsonNode r1 = body(validate(one, "operator"));
        assertThat(rule(r1, "DUPLICATE").get("outcome").asString()).isEqualTo("PASS"); // nothing else validated yet
        JsonNode r2 = body(validate(two, "operator"));
        JsonNode dup2 = rule(r2, "DUPLICATE");
        assertThat(dup2.get("outcome").asString()).isEqualTo("FAIL");
        assertThat(dup2.get("codes").toString()).contains("DUPLICATE_CHEQUE_REFERENCE");
        assertThat(dup2.get("references").get(0).get("id").asString()).isEqualTo(one.toString());
        assertThat(dup2.get("references").get(0).get("matchedOn").asString()).isEqualTo("CHEQUE_REFERENCE");
        // re-validating the first now sees the second, never itself
        JsonNode again = rule(body(validate(one, "operator")), "DUPLICATE");
        assertThat(again.get("references").get(0).get("id").asString()).isEqualTo(two.toString());
        assertThat(again.get("references")).hasSize(1);
        // a different cheque number is not a duplicate
        UUID three = t.cheque(ValidationTestSupport.sha('g'), t.payload("100002", 0.97, "AXIS BANK", "UTIB0MOCK01", 0.98, "999900000001", "Test Payee Alpha", "2026-11-20", List.of()), true);
        confirm(three, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null, 0, "operator");
        assertThat(rule(body(validate(three, "operator")), "DUPLICATE").get("outcome").asString()).isEqualTo("PASS");
    }

    @Test
    void concurrentValidationOfTheSameChequeReferenceReportsExactlyOneDuplicate() throws Exception {
        UUID a = t.cheque(ValidationTestSupport.sha('h'), t.goodPayload(), true);
        UUID b = t.cheque(ValidationTestSupport.sha('i'), t.goodPayload(), true);
        confirm(a, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
        confirm(b, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Boolean> runA = () -> flagged(validationService.run(a, "operator.demo", "127.0.0.1"));
            Callable<Boolean> runB = () -> flagged(validationService.run(b, "operator.demo", "127.0.0.1"));
            Future<Boolean> fa = pool.submit(runA), fb = pool.submit(runB);
            boolean ra = fa.get(), rb = fb.get();
            assertThat(ra ^ rb).as("exactly one of the two simultaneous runs sees the other as a duplicate").isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean flagged(com.massmutual.cheque.dto.ValidationRunResponse r) {
        return r.results().stream().anyMatch(x -> x.rule().equals("DUPLICATE") && x.codes().toString().contains("DUPLICATE_CHEQUE_REFERENCE"));
    }

    @Test
    void anUnreliablePriorNumberIsNotATrustedReference() throws Exception {
        String canara = t.payload("100001", 0.97, "CANARA BANK", "CNRB0MOCK01", 0.98, "999900000002", "Test Payee Alpha", "2026-11-20", List.of());
        UUID prior = t.cheque(ValidationTestSupport.sha('j'), canara, true);
        confirm(prior, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null, 0, "operator");
        validate(prior, "operator").andExpect(status().isOk());
        assertThat(runs.findFirstByChequeIdOrderByRunNumberDesc(prior).orElseThrow().isResolvedChequeNumberReliable()).isFalse(); // Canara: flagged

        UUID next = t.cheque(ValidationTestSupport.sha('k'), t.payload("100001", 0.97, "AXIS BANK", "CNRB0MOCK01", 0.98, "999900000002", "Test Payee Alpha", "2026-11-20", List.of()), true);
        confirm(next, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null, 0, "operator");
        JsonNode dup = rule(body(validate(next, "operator")), "DUPLICATE");
        assertThat(dup.get("outcome").asString()).isEqualTo("INCONCLUSIVE");
        assertThat(dup.get("codes").toString()).contains("PRIOR_CHEQUE_NUMBER_UNRELIABLE");
        assertThat(dup.get("references")).isEmpty();
    }

    // ---- privacy -------------------------------------------------------------------------------------------------
    @Test
    void noValuesInAuditRowsResultRowsOrLogs() throws Exception {
        UUID id = okCheque('a');
        confirmAll(id);
        confirm(id, "EXPECTED_PAYEE", "CORRECT", "Secret Expected Name", 0, "operator").andExpect(status().isOk());
        validate(id, "operator").andExpect(status().isOk());
        getJson("/api/v1/cheques/" + id + "/validation", "reviewer");

        List<String> secrets = List.of("999900000001", "Test Payee Alpha", "Secret Expected Name", "2026-11-20");
        String auditText = audit.findAll().stream().map(AuditLog::getAction).toList() + audit.findAll().toString();
        assertThat(audit.findAll()).extracting(AuditLog::getAction).contains("FIELD_CONFIRMED", "VALIDATION_COMPLETED");
        String auditJson = String.join(" ", jdbcAudit());
        String resultJson = results.findAll().stream().map(r -> r.getCodes() + r.getEvidence() + r.getPolicy() + r.getRefs() + r.getDetail()).reduce("", String::concat);
        String runJson = runs.findAll().stream().map(r -> String.valueOf(r.getInputsSnapshot())).reduce("", String::concat);
        String logText = logs.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("", String::concat);
        for (String s : secrets) {
            assertThat(auditJson).as("audit has no " + s.length() + "-char value").doesNotContain(s);
            assertThat(resultJson).doesNotContain(s);
            assertThat(runJson).doesNotContain(s);
            assertThat(logText).doesNotContain(s);
        }
        assertThat(auditText).isNotBlank();
    }

    private List<String> jdbcAudit() {
        return audit.findAll().stream().map(a -> String.valueOf(a.getAction()) + " " + auditValue(a)).toList();
    }

    private String auditValue(AuditLog a) {
        try {
            var f = AuditLog.class.getDeclaredField("newValue");
            f.setAccessible(true);
            return String.valueOf(f.get(a));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
