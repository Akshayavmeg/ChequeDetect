package com.massmutual.cheque.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.massmutual.cheque.config.StorageProperties;
import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** M6 end to end on H2 with the REAL security chain and persistence, all four modules ENABLED here by test properties only (never by shipped config). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.fraud.modules.TAMPERING=true", "app.fraud.modules.DUPLICATE=true", "app.fraud.modules.SIGNATURE=true", "app.fraud.modules.PATTERNS=true"})
@Import({FraudTestConfig.class, com.massmutual.cheque.validation.TestClockConfig.class})
class FraudIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired ChequeRepository cheques;
    @Autowired OcrExtractionRepository extractions;
    @Autowired ChequeFieldConfirmationRepository confirmations;
    @Autowired ValidationRunRepository m5Runs;
    @Autowired ValidationResultRepository m5Results;
    @Autowired FraudRunRepository fraudRuns;
    @Autowired FraudModuleResultRepository fraudModules;
    @Autowired FraudFindingRepository fraudFindings;
    @Autowired AuditLogRepository audit;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired StorageProperties storage;

    FraudTestSupport t;
    ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        t = new FraudTestSupport(mvc, mapper, users, cheques, extractions, confirmations, m5Runs, m5Results, fraudRuns, fraudModules, fraudFindings, audit, encoder, tx, java.nio.file.Path.of(storage.root()).toAbsolutePath().normalize());
        t.seedUsers();
        FraudTestConfig.AI.integrity = FraudFx.INTEGRITY_WITH_STRONG_INDICATOR;
        FraudTestConfig.AI.signature = FraudFx.SIGNATURE_LOCATED;
        FraudTestConfig.AI.failure = null;
        FraudTestConfig.AI.integrityCalls = 0;
        FraudTestConfig.AI.signatureCalls = 0;
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
        t.clean();
    }

    // ---- helpers -----------------------------------------------------------------------------------------------
    private ResultActions start(UUID id, String role) throws Exception {
        return mvc.perform(post("/api/v1/cheques/" + id + "/fraud-analysis").header("Authorization", t.token(role)));
    }

    private ResultActions read(String path, String role) throws Exception {
        return mvc.perform(get(path).header("Authorization", t.token(role)));
    }

    private JsonNode body(ResultActions a) throws Exception { return mapper.readTree(a.andReturn().getResponse().getContentAsString()); }

    private void await(UUID chequeId) throws Exception {
        for (int i = 0; i < 200; i++) {
            var latest = fraudRuns.findFirstByChequeIdOrderByRunNumberDesc(chequeId);
            if (latest.isPresent() && !"RUNNING".equals(latest.get().getStatus())) return;
            Thread.sleep(50);
        }
        throw new AssertionError("fraud analysis did not finish");
    }

    private JsonNode runAndRead(UUID id, String role) throws Exception {
        start(id, role).andExpect(status().isAccepted());
        await(id);
        return body(read("/api/v1/cheques/" + id + "/fraud-analysis", role).andExpect(status().isOk()));
    }

    private static JsonNode module(JsonNode run, String name) {
        for (JsonNode m : run.get("modules")) if (m.get("module").asString().equals(name)) return m;
        throw new AssertionError("no module " + name);
    }

    private static List<JsonNode> findings(JsonNode run, String tier) {
        List<JsonNode> out = new ArrayList<>();
        for (JsonNode f : run.get("findings")) if (f.get("tier").asString().equals(tier)) out.add(f);
        return out;
    }

    // ---- access control (enforced in the backend) ---------------------------------------------------------------
    @Test
    void operatorsRunAndReadFindings_administratorsOnlyRead_anonymousIsRefused() throws Exception {
        UUID id = t.cheque(FraudTestSupport.sha('a'), true);
        start(id, "admin").andExpect(status().isForbidden()); // an administrator monitors; it never runs an analysis
        assertThat(fraudRuns.count()).isZero();
        read("/api/v1/cheques/" + id + "/fraud-analysis", "admin").andExpect(status().isOk());
        read("/api/v1/cheques/" + id + "/fraud-analysis/history", "admin").andExpect(status().isOk());
        assertThat(runAndRead(id, "operator").get("status").asString()).isEqualTo("COMPLETED"); // role policy: the operator runs and views findings
        read("/api/v1/cheques/" + id + "/fraud-analysis/history", "operator").andExpect(status().isOk());
        // the image is no longer in this list: an OPERATOR may view the image of a cheque they uploaded (see ChequeImageAccessIntegrationTest)
        read("/api/v1/cheques/" + id + "/fraud-referral", "operator").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ANALYSED")); // after the operator's own run
        mvc.perform(post("/api/v1/cheques/" + id + "/fraud-analysis")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/cheques/" + id + "/fraud-referral")).andExpect(status().isUnauthorized());
        assertThat(fraudRuns.count()).isEqualTo(1); // only the operator's own run exists
    }

    @Test
    void operatorAndReviewerCanRunAndRead() throws Exception {
        UUID id = t.cheque(FraudTestSupport.sha('a'), true);
        for (String role : new String[] {"operator", "reviewer"}) {
            assertThat(runAndRead(id, role).get("status").asString()).isEqualTo("COMPLETED");
        }
        assertThat(body(read("/api/v1/cheques/" + id + "/fraud-analysis/history", "reviewer"))).hasSize(2);
    }

    // ---- the run -------------------------------------------------------------------------------------------------------
    @Test
    void aRunRecordsEveryModuleAndKeepsTheTiersApart() throws Exception {
        UUID id = t.cheque(FraudTestSupport.sha('a'), true);
        JsonNode run = runAndRead(id, "reviewer");
        assertThat(run.get("runNumber").asInt()).isEqualTo(1);
        assertThat(run.get("modules")).hasSize(5);
        assertThat(module(run, "ANOMALY").get("reasonCode").asString()).isEqualTo("MODULE_DISABLED"); // not enabled even when the M6 modules are
        assertThat(module(run, "TAMPERING").get("status").asString()).isEqualTo("COMPLETED");
        assertThat(module(run, "SIGNATURE").get("status").asString()).isEqualTo("INCONCLUSIVE");
        assertThat(module(run, "DUPLICATE").get("status").asString()).isEqualTo("INCONCLUSIVE"); // M5 has not run
        assertThat(module(run, "PATTERNS").get("status").asString()).isEqualTo("INCONCLUSIVE");
        // image facts are verified facts; the pixel indicator is an indicator capped at WEAK; signature comparison is not performed
        assertThat(findings(run, "VERIFIED_FINDING")).extracting(f -> f.get("code").asString()).containsExactlyInAnyOrder("SOFTWARE_TAG_PRESENT", "EDITOR_SOFTWARE_TAG");
        List<JsonNode> ind = findings(run, "SUSPICIOUS_INDICATOR");
        assertThat(ind).hasSize(1);
        assertThat(ind.get(0).get("strength").asString()).isEqualTo("WEAK");
        assertThat(ind.get(0).get("regions").get(0).get("bbox")).hasSize(4);
        assertThat(findings(run, "INCONCLUSIVE")).extracting(f -> f.get("code").asString()).contains("SIGNATURE_COMPARISON_NOT_PERFORMED", "NEAR_DUPLICATE_NOT_ASSESSED");
        assertThat(run.get("reviewPriority").asString()).isEqualTo("NONE_RAISED"); // a weak, capped, unevaluated indicator does not raise the band
        assertThat(run.get("context").get("ocrConfidence").asDouble()).isEqualTo(0.91); // shown beside, never combined
        assertThat(run.get("notice").asString()).contains("not proof of fraud");
        assertThat(run.get("stale").asBoolean()).isFalse();
        assertThat(module(run, "SIGNATURE").get("measurements").get("qualityUsable").asBoolean()).isTrue();
        String text = run.toString().toLowerCase();
        for (String w : new String[] {"\"probability", "\"score", "\"verdict", "\"decision", "\"approved", "\"rejected", "similarity"}) assertThat(text).doesNotContain(w);
    }

    @Test
    void m5DuplicateFactsAreImportedWithReferences_andFactsAloneDoNotRaiseTheBand() throws Exception {
        UUID other = t.cheque(FraudTestSupport.sha('b'), true);
        UUID id = t.cheque(FraudTestSupport.sha('b'), true);
        t.m5Run(id, "ACC-1", List.of(other));
        JsonNode run = runAndRead(id, "reviewer");
        JsonNode fact = findings(run, "VERIFIED_FINDING").stream().filter(f -> f.get("code").asString().equals("M5_DUPLICATE_FILE_SHA256")).findFirst().orElseThrow();
        assertThat(fact.get("references").get(0).get("id").asString()).isEqualTo(other.toString());
        assertThat(fact.get("strength").isNull()).isTrue();
        assertThat(module(run, "DUPLICATE").get("status").asString()).isEqualTo("COMPLETED");
        assertThat(run.get("reviewPriority").asString()).isEqualTo("NONE_RAISED");
        assertThat(run.get("context").get("validation").get("overall").asString()).isEqualTo("NEEDS_REVIEW"); // M5 side by side, unchanged
    }

    @Test
    void anAccountBurstRaisesAModerateIndicator_andTheOperatorOnlySeesAReferral() throws Exception {
        UUID id = t.cheque(FraudTestSupport.sha('c'), true);
        t.m5Run(id, "ACC-7", List.of());
        for (int i = 0; i < 10; i++) {
            UUID o = t.cheque(FraudTestSupport.sha((char) ('d' + i % 3)), true);
            t.m5Run(o, "ACC-7", List.of());
        }
        FraudTestConfig.AI.integrity = FraudFx.INTEGRITY_CLEAN;
        JsonNode run = runAndRead(id, "reviewer");
        JsonNode burst = findings(run, "SUSPICIOUS_INDICATOR").stream().filter(f -> f.get("code").asString().equals("ACCOUNT_BURST")).findFirst().orElseThrow();
        assertThat(burst.get("strength").asString()).isEqualTo("MODERATE");
        assertThat(burst.get("detail").get("comparedWith").asString()).isNotBlank();
        assertThat(run.get("reviewPriority").asString()).isEqualTo("ELEVATED");
        assertThat(run.get("priorityContributions").get(0).get("points").asInt()).isEqualTo(2);

        JsonNode referral = body(read("/api/v1/cheques/" + id + "/fraud-referral", "operator").andExpect(status().isOk()));
        assertThat(referral.get("status").asString()).isEqualTo("REFERRED_FOR_REVIEW");
        assertThat(referral.propertyNames()).containsExactlyInAnyOrder("chequeId", "status"); // nothing about modules, indicators or reasons
    }

    @Test
    void anAiOutageMakesOnlyTheImageModulesInconclusive_theRunStillCompletes() throws Exception {
        UUID id = t.cheque(FraudTestSupport.sha('a'), true);
        t.m5Run(id, "ACC-1", List.of());
        FraudTestConfig.AI.failure = new FraudAiException("AI_SERVICE_UNAVAILABLE");
        JsonNode run = runAndRead(id, "reviewer");
        assertThat(run.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(module(run, "TAMPERING").get("reasonCode").asString()).isEqualTo("AI_SERVICE_UNAVAILABLE");
        assertThat(module(run, "SIGNATURE").get("reasonCode").asString()).isEqualTo("AI_SERVICE_UNAVAILABLE");
        assertThat(module(run, "DUPLICATE").get("status").asString()).isEqualTo("COMPLETED");
        assertThat(module(run, "PATTERNS").get("status").asString()).isEqualTo("COMPLETED");
    }

    // ---- state rules ---------------------------------------------------------------------------------------------------
    @Test
    void ocrMustBeCompleted_unknownChequesAre404() throws Exception {
        UUID uploaded = t.cheque(FraudTestSupport.sha('a'), false);
        start(uploaded, "reviewer").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("OCR_NOT_COMPLETED"));
        start(UUID.randomUUID(), "reviewer").andExpect(status().isNotFound());
        read("/api/v1/cheques/" + UUID.randomUUID() + "/fraud-referral", "operator").andExpect(status().isNotFound());
        assertThat(fraudRuns.count()).isZero();
    }

    @Test
    void aRunningAnalysisBlocksASecondOne_aStaleOneIsReleased() throws Exception {
        UUID id = t.cheque(FraudTestSupport.sha('a'), true);
        fraudRuns.saveAndFlush(new FraudAnalysisRun(id, 1, null, "m6.1", "x")); // RUNNING
        start(id, "reviewer").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("FRAUD_ANALYSIS_IN_PROGRESS"));
        read("/api/v1/cheques/" + id + "/fraud-referral", "operator").andExpect(jsonPath("$.status").value("IN_PROGRESS"));
        jdbc.update("update fraud_analysis_runs set started_at = ? where cheque_id = ?", java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(3600)), id);
        start(id, "reviewer").andExpect(status().isAccepted());
        await(id);
        var all = fraudRuns.findByChequeIdOrderByRunNumberDesc(id);
        assertThat(all).extracting(FraudAnalysisRun::getStatus).containsExactly("COMPLETED", "FAILED");
        assertThat(all.get(1).getErrorCode()).isEqualTo("STALE_RUN");
    }

    @Test
    void aReRunAppendsHistoryAndAChangedM5RunMarksTheLastRunStale() throws Exception {
        UUID id = t.cheque(FraudTestSupport.sha('a'), true);
        runAndRead(id, "reviewer");
        assertThat(runAndRead(id, "reviewer").get("runNumber").asInt()).isEqualTo(2);
        t.m5Run(id, "ACC-1", List.of()); // M5 validated the cheque after the analysis
        assertThat(body(read("/api/v1/cheques/" + id + "/fraud-analysis", "reviewer")).get("stale").asBoolean()).isTrue();
    }

    @Test
    void m1ToM5DataIsNotModifiedByAFraudRun() throws Exception {
        UUID other = t.cheque(FraudTestSupport.sha('b'), true);
        UUID id = t.cheque(FraudTestSupport.sha('b'), true);
        t.m5Run(id, "ACC-1", List.of(other));
        t.confirm(id, "PAYEE_NAME", "Test Payee Alpha");
        long runs = m5Runs.count(), results = m5Results.count(), conf = confirmations.count(), ocr = extractions.count();
        runAndRead(id, "reviewer");
        assertThat(cheques.findById(id).orElseThrow().getStatus()).isEqualTo("OCR_COMPLETED");
        assertThat(m5Runs.count()).isEqualTo(runs);
        assertThat(m5Results.count()).isEqualTo(results);
        assertThat(confirmations.count()).isEqualTo(conf);
        assertThat(extractions.count()).isEqualTo(ocr);
        read("/api/v1/cheques/" + id + "/ocr", "reviewer").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OCR_COMPLETED"));
    }

    // ---- image endpoint ------------------------------------------------------------------------------------------------
    @Test
    void theOriginalImageIsServedToAdminAndReviewer_neverCached_andEveryViewIsAudited() throws Exception {
        UUID id = t.cheque(FraudTestSupport.sha('a'), true);
        Path file = Path.of(storage.root()).toAbsolutePath().normalize().resolve(cheques.findById(id).orElseThrow().getImagePath());
        Files.write(file, new byte[] {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3});
        try {
            read("/api/v1/cheques/" + id + "/image", "reviewer").andExpect(status().isOk()).andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff")).andExpect(header().string("Content-Security-Policy", "sandbox"))
                    .andExpect(header().string("Content-Type", "image/png"));
            mvc.perform(get("/api/v1/cheques/" + id + "/image")).andExpect(status().isUnauthorized());
            assertThat(audit.findAll()).extracting(AuditLog::getAction).containsOnlyOnce("CHEQUE_IMAGE_VIEWED");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    // ---- audit and privacy ---------------------------------------------------------------------------------------------
    @Test
    void auditRowsAndLogsCarryNoChequeValues() throws Exception {
        UUID id = t.cheque(FraudTestSupport.sha('a'), true);
        t.m5Run(id, "ACC-1", List.of());
        t.confirm(id, "PAYEE_NAME", "Test Payee Alpha");
        runAndRead(id, "reviewer");
        assertThat(audit.findAll()).extracting(AuditLog::getAction).contains("FRAUD_ANALYSIS_STARTED", "FRAUD_ANALYSIS_COMPLETED", "FRAUD_EVIDENCE_VIEWED");
        String auditText = audit.findAll().stream().map(a -> a.getAction() + " " + auditValue(a)).reduce("", String::concat);
        String rows = fraudFindings.findAll().stream().map(f -> f.getEvidence() + f.getDetail() + f.getRefs() + f.getRegions()).reduce("", String::concat)
                + fraudModules.findAll().stream().map(m -> m.getMeasurements() + m.getLimitations()).reduce("", String::concat);
        String logText = logs.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("", String::concat);
        for (String secret : List.of("999900000001", "Test Payee Alpha", "invented text", "2026-11-20", "100001")) {
            assertThat(auditText).doesNotContain(secret);
            assertThat(rows).doesNotContain(secret);
            assertThat(logText).doesNotContain(secret);
        }
        assertThat(FraudTestConfig.AI.lastBoxes).doesNotContain("invented text"); // only boxes reached the AI client, never recognised text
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
