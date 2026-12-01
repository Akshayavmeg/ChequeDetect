package com.massmutual.cheque.progress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.OcrExtraction;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Progress is derived from persisted state only: it can never reach 100 before every enabled stage has a saved result, and disabled stages are skipped. */
@SpringBootTest
@AutoConfigureMockMvc
class ProgressIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques; @Autowired OcrExtractionRepository extractions;
    @Autowired AuditLogRepository audit; @Autowired PasswordEncoder encoder; @Autowired PlatformTransactionManager tx;
    String token;

    @BeforeEach
    void setUp() throws Exception {
        clean();
        users.save(new User("operator.demo", "operator.demo@massmutual.test", encoder.encode("Massmutual@123"), Role.OPERATOR));
        token = "Bearer " + mapper.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"operator.demo@massmutual.test\",\"password\":\"Massmutual@123\"}")).andReturn().getResponse().getContentAsString()).get("accessToken").asString();
    }

    @AfterEach
    void clean() { extractions.deleteAll(); cheques.deleteAll(); audit.deleteAll(); users.deleteAll(); }

    UUID cheque() { User u = users.findAll().get(0); return cheques.saveAndFlush(new Cheque(u, "t/" + UUID.randomUUID() + ".png", "s.png", "image/png", 1, UUID.randomUUID().toString().replace("-", "").repeat(2))).getId(); }

    JsonNode progress(UUID id) throws Exception { return mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/progress").header("Authorization", token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()); }

    String st(JsonNode p, String key) { for (JsonNode s : p.get("stages")) if (s.get("key").asString().equals(key)) return s.get("status").asString(); return null; }

    @Test
    void uploadedChequeIsNotComplete_andDisabledStagesAreSkippedAndNotCounted() throws Exception {
        JsonNode p = progress(cheque());
        assertThat(st(p, "UPLOAD")).isEqualTo("COMPLETED"); assertThat(st(p, "OCR")).isEqualTo("PENDING"); assertThat(st(p, "VALIDATION")).isEqualTo("PENDING");
        assertThat(st(p, "DUAL_OCR")).isEqualTo("SKIPPED"); assertThat(st(p, "ENHANCEMENT")).isEqualTo("SKIPPED"); assertThat(st(p, "FIELD_LOCALISATION")).isEqualTo("SKIPPED");
        assertThat(p.get("percent").asInt()).isEqualTo(33); // 1 of 3 counted stages (upload, OCR, validation)
        assertThat(p.get("allDone").asBoolean()).isFalse(); assertThat(p.get("currentStage").asString()).isEqualTo("OCR");
    }

    @Test
    void ocrProcessingIsRunningAndFailureIsReportedWithRetry() throws Exception {
        UUID id = cheque();
        new TransactionTemplate(tx).executeWithoutResult(s -> cheques.claimForOcr(id, OffsetDateTime.now(), OffsetDateTime.now().minusMinutes(5)));
        JsonNode p = progress(id);
        assertThat(st(p, "OCR")).isEqualTo("RUNNING"); assertThat(p.get("currentStage").asString()).isEqualTo("OCR"); assertThat(p.get("percent").asInt()).isEqualTo(33);
        new TransactionTemplate(tx).executeWithoutResult(s -> { cheques.finishOcr(id, "OCR_FAILED"); OcrExtraction e = new OcrExtraction(id); e.fail("AI_SERVICE_TIMEOUT"); extractions.save(e); });
        p = progress(id);
        assertThat(st(p, "OCR")).isEqualTo("FAILED"); assertThat(p.get("anyFailed").asBoolean()).isTrue();
        JsonNode ocr = p.get("stages").get(1); assertThat(ocr.get("errorCode").asString()).isEqualTo("AI_SERVICE_TIMEOUT"); assertThat(ocr.get("retryable").asBoolean()).isTrue();
    }

    @Test
    void hundredPercentOnlyAfterEveryEnabledStageIsSaved() throws Exception {
        UUID id = cheque();
        new TransactionTemplate(tx).executeWithoutResult(s -> { cheques.claimForOcr(id, OffsetDateTime.now(), OffsetDateTime.now().minusMinutes(5)); cheques.finishOcr(id, "OCR_COMPLETED"); OcrExtraction e = new OcrExtraction(id); e.succeed("m", "{}", false); extractions.save(e); });
        JsonNode p = progress(id);
        assertThat(st(p, "OCR")).isEqualTo("COMPLETED"); assertThat(p.get("percent").asInt()).isEqualTo(66); assertThat(p.get("allDone").asBoolean()).isFalse(); assertThat(p.get("currentStage").asString()).isEqualTo("VALIDATION");
        mvc.perform(post("/api/v1/cheques/" + id + "/validation").header("Authorization", token)); // may complete or refuse: only a saved COMPLETED run counts
        p = progress(id);
        assertThat(p.get("allDone").asBoolean()).isEqualTo("COMPLETED".equals(st(p, "VALIDATION")));
        assertThat(p.get("percent").asInt() == 100).isEqualTo(p.get("allDone").asBoolean());
    }

    @Test
    void unknownChequeIs404AndReadingProgressWritesNothing() throws Exception {
        mvc.perform(get("/api/v1/cheques/" + UUID.randomUUID() + "/progress").header("Authorization", token)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/cheques/" + UUID.randomUUID() + "/progress")).andExpect(status().isUnauthorized());
        UUID id = cheque(); long before = audit.count(); progress(id); progress(id);
        assertThat(audit.count()).isEqualTo(before);
    }
}
