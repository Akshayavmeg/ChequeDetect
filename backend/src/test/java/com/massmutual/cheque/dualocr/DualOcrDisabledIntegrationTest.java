package com.massmutual.cheque.dualocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.dualocr.DualOcrTestSupport.FakeClient;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.storage.FileStorageService;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** The SHIPPED configuration: the experimental feature is disabled, so nothing runs, nothing is stored and no call leaves the process. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(DualOcrDisabledIntegrationTest.Fake.class)
class DualOcrDisabledIntegrationTest {
    @TestConfiguration
    static class Fake {
        @Bean @Primary FakeClient fakeDualClient() { return new FakeClient(); }
    }

    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques; @Autowired OcrExtractionRepository extractions;
    @Autowired ChequeFieldConfirmationRepository confirmations; @Autowired AuditLogRepository audit; @Autowired PasswordEncoder encoder; @Autowired PlatformTransactionManager tx;
    @Autowired FileStorageService storage; @Autowired DualOcrRunRepository runs; @Autowired DualOcrResultRepository results; @Autowired DualOcrSelectionRepository selections;
    @Autowired DualOcrProperties props; @Autowired FakeClient fake;
    DualOcrTestSupport t;

    @BeforeEach
    void setUp() { t = new DualOcrTestSupport(mvc, mapper, users, cheques, extractions, confirmations, audit, encoder, tx, storage, runs, results, selections); t.seedUsers(); }

    @AfterEach
    void tearDown() { t.clean(); }

    @Test
    void theBoundConfigurationIsDisabled() { assertThat(props.enabled()).isFalse(); }

    @Test
    void whileDisabledEverythingIsRefusedOrReportsDisabledAndNothingIsStoredOrCalled() throws Exception {
        UUID id = t.cheque(true);
        String op = t.token("operator"), rev = t.token("reviewer");
        assertThat(mapper.readTree(mvc.perform(get("/api/v1/dual-ocr/status").header("Authorization", rev)).andReturn().getResponse().getContentAsString()).get("enabled").asBoolean()).isFalse();
        assertThat(mapper.readTree(mvc.perform(post("/api/v1/cheques/" + id + "/dual-ocr").header("Authorization", op)).andExpect(status().isConflict()).andReturn().getResponse().getContentAsString())
                .get("errorCode").asString()).isEqualTo("DUAL_OCR_DISABLED");
        assertThat(mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/dual-ocr").header("Authorization", rev)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .get("status").asString()).isEqualTo("DISABLED");
        mvc.perform(post("/api/v1/cheques/" + id + "/dual-ocr/selections").header("Authorization", op).contentType(MediaType.APPLICATION_JSON)
                .content("{\"runId\":\"" + UUID.randomUUID() + "\",\"field\":\"PAYEE_NAME\",\"source\":\"MANUAL\",\"value\":\"Some Name\",\"expectedVersion\":0}")).andExpect(status().isConflict());
        assertThat(fake.calls.get()).isZero();
        assertThat(runs.count() + results.count() + selections.count() + confirmations.count()).isZero();
    }

    @Test
    void theStandardOcrResultStillWorksWhileDisabled() throws Exception {
        UUID id = t.cheque(true);
        var body = mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", t.token("reviewer"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(body.get("status").asString()).isEqualTo("OCR_COMPLETED");
        assertThat(body.get("result").get("fields").get("payeeName").get("value").asString()).isEqualTo("Production Payee");
    }
}
