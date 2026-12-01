package com.massmutual.cheque.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The SHIPPED configuration (every module flag false): a run completes, assesses nothing, touches neither the image nor the AI service. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(FraudTestConfig.class)
class FraudDisabledIntegrationTest {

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
    @Autowired FraudProperties props;
    @Autowired com.massmutual.cheque.config.StorageProperties storage;

    FraudTestSupport t;

    @BeforeEach
    void setUp() {
        t = new FraudTestSupport(mvc, mapper, users, cheques, extractions, confirmations, m5Runs, m5Results, fraudRuns, fraudModules, fraudFindings, audit, encoder, tx, java.nio.file.Path.of(storage.root()).toAbsolutePath().normalize());
        t.seedUsers();
        FraudTestConfig.AI.integrityCalls = 0;
        FraudTestConfig.AI.signatureCalls = 0;
    }

    @AfterEach
    void tearDown() { t.clean(); }

    @Test
    void theBoundConfigurationHasEveryModuleDisabled() {
        for (FraudModule m : FraudModule.values()) assertThat(props.enabled(m)).as(m.name()).isFalse();
    }

    @Test
    void aRunAssessesNothingAndCallsNothing() throws Exception {
        UUID id = t.cheque(FraudTestSupport.sha('a'), true);
        mvc.perform(post("/api/v1/cheques/" + id + "/fraud-analysis").header("Authorization", t.token("reviewer"))).andExpect(status().isAccepted());
        for (int i = 0; i < 200 && fraudRuns.findFirstByChequeIdOrderByRunNumberDesc(id).filter(r -> "RUNNING".equals(r.getStatus())).isPresent(); i++) Thread.sleep(50);
        JsonNode run = mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/fraud-analysis").header("Authorization", t.token("reviewer"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(run.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(run.get("reviewPriority").asString()).isEqualTo("NONE_RAISED");
        assertThat(run.get("modules")).hasSize(5); // four M6 modules + ANOMALY (M7 Stage 2, no detector yet)
        for (JsonNode m : run.get("modules")) {
            assertThat(m.get("status").asString()).isEqualTo("NOT_ASSESSED");
            assertThat(m.get("reasonCode").asString()).isEqualTo("MODULE_DISABLED");
        }
        assertThat(run.get("findings")).isEmpty();
        assertThat(run.get("modulesNotAssessed")).hasSize(5);
        assertThat(FraudTestConfig.AI.integrityCalls + FraudTestConfig.AI.signatureCalls).isZero();
        // an operator sees that nothing was analysed, not "analysed and clear"
        assertThat(mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/fraud-referral").header("Authorization", t.token("operator"))).andReturn().getResponse().getContentAsString()).get("status").asString())
                .isEqualTo("NOT_ANALYSED");
    }

    // ---- OCR field highlighting: who may fetch the original image (shipped configuration) ----------------------------------------------------
    private static final byte[] PNG_BYTES = {(byte) 0x89, 'P', 'N', 'G', 9, 8, 7, 6, 5};

    private java.nio.file.Path stored(UUID chequeId) throws Exception {
        java.nio.file.Path f = java.nio.file.Path.of(storage.root()).toAbsolutePath().normalize().resolve(cheques.findById(chequeId).orElseThrow().getImagePath());
        java.nio.file.Files.createDirectories(f.getParent());
        java.nio.file.Files.write(f, PNG_BYTES);
        return f;
    }

    private UUID chequeUploadedBy(String username, char sha) throws Exception {
        User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).orElseThrow();
        String path = "fraud-test/" + UUID.randomUUID() + ".png";
        Cheque c = cheques.saveAndFlush(new Cheque(u, path, "scan.png", "image/png", 10, FraudTestSupport.sha(sha)));
        stored(c.getId());
        return c.getId();
    }

    private org.springframework.test.web.servlet.ResultActions image(UUID id, String role) throws Exception {
        return mvc.perform(get("/api/v1/cheques/" + id + "/image").header("Authorization", t.token(role)));
    }

    @Test
    void anOperatorViewsTheImageOfTheirOwnUpload_withTheSameProtectiveHeaders_andTheViewIsAudited() throws Exception {
        UUID own = chequeUploadedBy("operator.demo", 'a');
        java.nio.file.Path file = stored(own);
        try {
            byte[] body = image(own, "operator").andExpect(status().isOk()).andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff")).andExpect(header().string("Content-Security-Policy", "sandbox"))
                    .andExpect(header().string("Content-Type", "image/png")).andReturn().getResponse().getContentAsByteArray();
            assertThat(body).isEqualTo(PNG_BYTES);                                                  // the original bytes, untouched
            assertThat(java.nio.file.Files.readAllBytes(file)).isEqualTo(PNG_BYTES);                // and still the original on disk
            UUID operatorId = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.demo", "operator.demo").orElseThrow().getId();
            assertThat(audit.findAll()).filteredOn(a -> a.getAction().equals("CHEQUE_IMAGE_VIEWED")).singleElement()
                    .satisfies(a -> { assertThat(a.getEntityId()).isEqualTo(own); assertThat(a.getPerformedBy()).isEqualTo(operatorId); });
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }

    @Test
    void anOperatorCannotViewAnotherUsersUpload_theAttemptIsAudited_andNoImageIsSent() throws Exception {
        UUID byAdmin = chequeUploadedBy("admin.demo", 'b');
        users.save(new User("operator2.demo", "operator2.demo@massmutual.test", encoder.encode("Massmutual@123"), Role.OPERATOR));
        UUID byOperator = chequeUploadedBy("operator.demo", 'c');
        java.nio.file.Path f1 = stored(byAdmin), f2 = stored(byOperator);
        try {
            image(byAdmin, "operator").andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("IMAGE_ACCESS_DENIED"));
            mvc.perform(get("/api/v1/cheques/" + byOperator + "/image").header("Authorization", tokenFor("operator2.demo@massmutual.test"))).andExpect(status().isForbidden());   // a second operator, not the uploader
            String denied = mvc.perform(get("/api/v1/cheques/" + byAdmin + "/image").header("Authorization", t.token("operator"))).andReturn().getResponse().getContentAsString();
            assertThat(denied).doesNotContain("PNG");
            assertThat(audit.findAll()).extracting(AuditLog::getAction).contains("CHEQUE_IMAGE_ACCESS_DENIED").doesNotContain("CHEQUE_IMAGE_VIEWED");
            assertThat(audit.findAll().stream().filter(a -> a.getAction().equals("CHEQUE_IMAGE_ACCESS_DENIED")).count()).isEqualTo(3);
        } finally {
            java.nio.file.Files.deleteIfExists(f1);
            java.nio.file.Files.deleteIfExists(f2);
        }
    }

    private String tokenFor(String email) throws Exception {
        String body = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/login").contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + email + "\",\"password\":\"Massmutual@123\"}")).andReturn().getResponse().getContentAsString();
        return "Bearer " + mapper.readTree(body).get("accessToken").asString();
    }

    @Test
    void adminAndReviewerKeepAccessToEveryChequeImage_anonymousIsRefused_unknownIsNotFound() throws Exception {
        UUID byOperator = chequeUploadedBy("operator.demo", 'd');
        UUID byAdmin = chequeUploadedBy("admin.demo", 'e');
        java.nio.file.Path f1 = stored(byOperator), f2 = stored(byAdmin);
        try {
            for (UUID id : new UUID[] {byOperator, byAdmin}) {
                image(id, "admin").andExpect(status().isOk());
                image(id, "reviewer").andExpect(status().isOk());
            }
            mvc.perform(get("/api/v1/cheques/" + byOperator + "/image")).andExpect(status().isUnauthorized());
            image(UUID.randomUUID(), "operator").andExpect(status().isNotFound());
            image(UUID.randomUUID(), "admin").andExpect(status().isNotFound());
            assertThat(audit.findAll().stream().filter(a -> a.getAction().equals("CHEQUE_IMAGE_VIEWED")).count()).isEqualTo(4);
        } finally {
            java.nio.file.Files.deleteIfExists(f1);
            java.nio.file.Files.deleteIfExists(f2);
        }
    }
}
