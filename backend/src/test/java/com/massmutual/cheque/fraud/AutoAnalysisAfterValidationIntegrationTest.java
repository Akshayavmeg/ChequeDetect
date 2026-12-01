package com.massmutual.cheque.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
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

/**
 * Auto M6/M7 after M5 (opt-in flag switched on here): validation completing starts exactly one run, each module is judged on its own, an anomaly module
 * without usable history is never shown as completed, and the neutral stage endpoint is readable by every role without evidence detail.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.fraud.modules.TAMPERING=true", "app.fraud.modules.PATTERNS=true", "app.fraud.modules.ANOMALY=true", "app.fraud.auto-after-validation=true"})
@Import({FraudTestConfig.class, com.massmutual.cheque.validation.TestClockConfig.class})
class AutoAnalysisAfterValidationIntegrationTest {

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
    @Autowired StorageProperties storage;

    FraudTestSupport t;

    @BeforeEach
    void setUp() {
        t = new FraudTestSupport(mvc, mapper, users, cheques, extractions, confirmations, m5Runs, m5Results, fraudRuns, fraudModules, fraudFindings, audit, encoder, tx, java.nio.file.Path.of(storage.root()).toAbsolutePath().normalize());
        t.seedUsers();
        FraudTestConfig.AI.integrity = FraudFx.INTEGRITY_WITH_STRONG_INDICATOR;
        FraudTestConfig.AI.signature = FraudFx.SIGNATURE_LOCATED;
        FraudTestConfig.AI.failure = null;
    }

    @AfterEach
    void tearDown() { t.clean(); }

    private void awaitRun(UUID id) throws Exception {
        for (int i = 0; i < 200; i++) {
            var latest = fraudRuns.findFirstByChequeIdOrderByRunNumberDesc(id);
            if (latest.isPresent() && !"RUNNING".equals(latest.get().getStatus())) return;
            Thread.sleep(50);
        }
        throw new AssertionError("no finished run");
    }

    @Test
    void validationCompletionStartsOneAnalysis_andStagesAreReportedNeutrally() throws Exception {
        UUID id = t.cheque(FraudTestSupport.sha('a'), true);
        String op = t.token("operator");
        mvc.perform(get("/api/v1/cheques/" + id + "/analysis-status").header("Authorization", op)).andExpect(status().isOk())
                .andExpect(jsonPath("$.m6.status").value("PENDING")).andExpect(jsonPath("$.m7.status").value("PENDING")).andExpect(jsonPath("$.autoAfterValidation").value(true));
        assertThat(fraudRuns.findFirstByChequeIdOrderByRunNumberDesc(id)).isEmpty();

        mvc.perform(post("/api/v1/cheques/" + id + "/validation").header("Authorization", op)).andExpect(status().isOk()); // M5 completes; M6/M7 follow
        awaitRun(id);
        assertThat(fraudRuns.findByChequeIdOrderByRunNumberDesc(id)).hasSize(1);
        assertThat(fraudRuns.findFirstByChequeIdOrderByRunNumberDesc(id).get().getStatus()).isEqualTo("COMPLETED");

        for (String role : new String[] {"operator", "reviewer", "admin"}) {
            String body = mvc.perform(get("/api/v1/cheques/" + id + "/analysis-status").header("Authorization", t.token(role))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.m6.status").value("COMPLETED"))
                    .andReturn().getResponse().getContentAsString();
            String m7 = mapper.readTree(body).get("m7").get("status").asString();
            assertThat(m7).isIn("INSUFFICIENT_DATA", "NOT_ASSESSED"); // never "COMPLETED" without confirmed history, never fabricated
            assertThat(body).doesNotContain("findings").doesNotContain("evidence");
        }
    }

    @Test
    void modulesAreIndependent_anAiFailureDoesNotStopAnomalyOrPatterns() throws Exception {
        FraudTestConfig.AI.failure = new FraudAiException("AI_UNAVAILABLE");
        UUID id = t.cheque(FraudTestSupport.sha('b'), true);
        mvc.perform(post("/api/v1/cheques/" + id + "/validation").header("Authorization", t.token("operator"))).andExpect(status().isOk());
        awaitRun(id);
        var rows = fraudModules.findByRunId(fraudRuns.findFirstByChequeIdOrderByRunNumberDesc(id).get().getId());
        assertThat(rows.stream().filter(r -> r.getModule().equals("ANOMALY")).findFirst().get().getStatus()).isNotEqualTo("ERROR");
        assertThat(rows.stream().filter(r -> r.getModule().equals("PATTERNS")).findFirst().get().getStatus()).isNotEqualTo("ERROR");
    }

    @Test
    void reviewerCannotRunValidation_andNothingStartsWithoutIt() throws Exception {
        UUID id = t.cheque(FraudTestSupport.sha('c'), true);
        mvc.perform(post("/api/v1/cheques/" + id + "/validation").header("Authorization", t.token("reviewer"))).andExpect(status().isForbidden());
        assertThat(fraudRuns.findFirstByChequeIdOrderByRunNumberDesc(id)).isEmpty();
    }
}
