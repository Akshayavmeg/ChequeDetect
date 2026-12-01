package com.massmutual.cheque.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.ocr.OcrClient;
import com.massmutual.cheque.ocr.OcrClientException;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import javax.imageio.ImageIO;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** M4: OCR trigger/poll API through the real security filter chain with a scripted AI client (no network). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(OcrIntegrationTest.FakeAi.class)
class OcrIntegrationTest {

    static class FakeClient implements OcrClient {
        volatile Function<byte[], String> behaviour;
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public String extract(byte[] file) {
            calls.incrementAndGet();
            return behaviour.apply(file);
        }
    }

    @TestConfiguration
    static class FakeAi {
        @Bean
        @Primary
        FakeClient fakeOcrClient() {
            return new FakeClient();
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private ChequeRepository chequeRepository;
    @Autowired private OcrExtractionRepository extractionRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private FakeClient fake;
    @Autowired private org.springframework.transaction.PlatformTransactionManager txManager;

    @BeforeEach
    void seed() {
        clean();
        fake.calls.set(0);
        fake.behaviour = file -> ocrJson(sha(file), false, null);
        for (Role r : Role.values()) {
            String n = r.name().toLowerCase() + ".demo";
            userRepository.save(new User(n, n + "@massmutual.test", passwordEncoder.encode("Massmutual@123"), r));
        }
    }

    @AfterEach
    void clean() {
        extractionRepository.deleteAll();
        chequeRepository.deleteAll();
        auditLogRepository.deleteAll();
        userRepository.deleteAll();
    }

    // ---- happy path ---------------------------------------------------------------------------

    @Test
    void operatorRunsOcrAndEveryRoleCanReadTheResult() throws Exception {
        String id = uploadAs("operator");
        mockMvc.perform(post("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer("operator")))
                .andExpect(status().isAccepted());
        awaitStatus(id, "OCR_COMPLETED");

        for (String role : new String[] {"admin", "operator", "reviewer"}) {
            mockMvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer(role)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("OCR_COMPLETED"))
                    .andExpect(jsonPath("$.result.fields.chequeNumber.value").value("123456"))
                    .andExpect(jsonPath("$.result.fields.payeeName.status").value("NOT_FOUND"))
                    .andExpect(jsonPath("$.manualReviewRecommended").value(false))
                    .andExpect(content().string(not(containsString("storage"))))
                    .andExpect(content().string(not(containsString("test-only-internal-api-key"))));
        }
        mockMvc.perform(get("/api/v1/cheques/" + id).header("Authorization", bearer("reviewer")))
                .andExpect(jsonPath("$.status").value("OCR_COMPLETED"));
        // the audit trail records that OCR ran, never what it read
        assertThat(auditLogRepository.findAll()).extracting(AuditLog::getAction).contains("OCR_STARTED", "OCR_COMPLETED");
        assertThat(auditLogRepository.findAll().toString()).doesNotContain("123456").doesNotContain("UTIB");
    }

    @Test
    void manualReviewRecommendationIsStoredAndReturnedAsARecommendationOnly() throws Exception {
        fake.behaviour = file -> ocrJson(sha(file), true, "CANARA_CHEQUE_NUMBER_UNRELIABLE");
        String id = uploadAs("operator");
        startOcr(id, "operator").andExpect(status().isAccepted());
        awaitStatus(id, "OCR_COMPLETED");
        mockMvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer("reviewer")))
                .andExpect(jsonPath("$.manualReviewRecommended").value(true))
                .andExpect(jsonPath("$.result.manualReview.reasons[0]").value("CANARA_CHEQUE_NUMBER_UNRELIABLE"))
                .andExpect(content().string(not(containsString("APPROVED"))));
    }

    // ---- permissions ---------------------------------------------------------------------------

    @Test
    void reviewerCannotStartOcrAndAnonymousCannotDoAnything() throws Exception {
        String id = uploadAs("operator");
        startOcr(id, "reviewer").andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/cheques/" + id + "/ocr")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/cheques/" + id + "/ocr")).andExpect(status().isUnauthorized());
        assertThat(fake.calls.get()).isZero();
        assertThat(chequeRepository.findById(UUID.fromString(id)).orElseThrow().getStatus()).isEqualTo("UPLOADED");
    }

    @Test
    void administratorCannotStartOcr_roleSeparation() throws Exception {
        String id = uploadAs("operator");
        startOcr(id, "admin").andExpect(status().isForbidden());
        assertThat(fake.calls.get()).isZero();
        assertThat(chequeRepository.findById(UUID.fromString(id)).orElseThrow().getStatus()).isEqualTo("UPLOADED");
    }

    @Test
    void unknownChequeIs404() throws Exception {
        startOcr(UUID.randomUUID().toString(), "operator").andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/cheques/" + UUID.randomUUID() + "/ocr").header("Authorization", bearer("admin"))).andExpect(status().isNotFound());
    }

    // ---- duplicate / conflicting processing -----------------------------------------------------

    @Test
    void secondRequestWhileRunningIs409AndCallsTheAiServiceOnce() throws Exception {
        CountDownLatch release = new CountDownLatch(1), entered = new CountDownLatch(1);
        fake.behaviour = file -> {
            entered.countDown();
            try { release.await(10, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            return ocrJson(sha(file), false, null);
        };
        String id = uploadAs("operator");
        startOcr(id, "operator").andExpect(status().isAccepted());
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        startOcr(id, "operator").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("OCR_IN_PROGRESS"));
        mockMvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer("admin")))
                .andExpect(jsonPath("$.status").value("OCR_PROCESSING")).andExpect(jsonPath("$.retryable").value(false));
        release.countDown();
        awaitStatus(id, "OCR_COMPLETED");
        assertThat(fake.calls.get()).isEqualTo(1);
    }

    @Test
    void completedOcrCannotBeRerun() throws Exception {
        String id = uploadAs("operator");
        startOcr(id, "operator").andExpect(status().isAccepted());
        awaitStatus(id, "OCR_COMPLETED");
        startOcr(id, "operator").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("OCR_ALREADY_COMPLETED"));
        assertThat(fake.calls.get()).isEqualTo(1);
    }

    @Test
    void aStuckRunIsRecoverableOnlyAfterTheStaleWindow() throws Exception {
        String id = uploadAs("operator");
        var c = chequeRepository.findById(UUID.fromString(id)).orElseThrow();
        // simulate a crashed worker: PROCESSING, started long ago
        new org.springframework.transaction.support.TransactionTemplate(txManager).executeWithoutResult(
                st -> chequeRepository.claimForOcr(c.getId(), java.time.OffsetDateTime.now().minusHours(1), java.time.OffsetDateTime.now().minusHours(2)));
        mockMvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer("admin"))).andExpect(jsonPath("$.retryable").value(true));
        startOcr(id, "operator").andExpect(status().isAccepted());
        awaitStatus(id, "OCR_COMPLETED");
    }

    // ---- AI service failures --------------------------------------------------------------------

    @Test
    void serviceUnavailableFailsGracefullyAndCanBeRetried() throws Exception {
        fake.behaviour = file -> { throw new OcrClientException("AI_SERVICE_UNAVAILABLE"); };
        String id = uploadAs("operator");
        startOcr(id, "operator").andExpect(status().isAccepted());
        awaitStatus(id, "OCR_FAILED");
        mockMvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer("operator")))
                .andExpect(jsonPath("$.errorCode").value("AI_SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(jsonPath("$.result").doesNotExist());

        fake.behaviour = file -> ocrJson(sha(file), false, null); // service is back
        startOcr(id, "operator").andExpect(status().isAccepted());
        awaitStatus(id, "OCR_COMPLETED");
        assertThat(extractionRepository.count()).isEqualTo(1); // upserted, not duplicated
        mockMvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer("operator"))).andExpect(jsonPath("$.errorCode").doesNotExist());
    }

    @Test
    void timeoutIsReportedAsRetryable() throws Exception {
        fake.behaviour = file -> { throw new OcrClientException("AI_SERVICE_TIMEOUT"); };
        String id = uploadAs("operator");
        startOcr(id, "operator");
        awaitStatus(id, "OCR_FAILED");
        mockMvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer("operator")))
                .andExpect(jsonPath("$.errorCode").value("AI_SERVICE_TIMEOUT")).andExpect(jsonPath("$.retryable").value(true));
    }

    @Test
    void anInvalidAiResponseIsRejectedAndNothingIsStored() throws Exception {
        fake.behaviour = file -> "{\"decision\":\"APPROVED\"}";
        String id = uploadAs("operator");
        startOcr(id, "operator");
        awaitStatus(id, "OCR_FAILED");
        mockMvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer("operator")))
                .andExpect(jsonPath("$.errorCode").value("AI_RESPONSE_INVALID")).andExpect(jsonPath("$.retryable").value(false))
                .andExpect(jsonPath("$.result").doesNotExist());
        assertThat(extractionRepository.findByChequeId(UUID.fromString(id)).orElseThrow().getPayload()).isNull();
    }

    @Test
    void aResultForADifferentFileIsNeverAssociatedWithTheCheque() throws Exception {
        fake.behaviour = file -> ocrJson("f".repeat(64), false, null);
        String id = uploadAs("operator");
        startOcr(id, "operator");
        awaitStatus(id, "OCR_FAILED");
        mockMvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer("operator")))
                .andExpect(jsonPath("$.errorCode").value("AI_RESPONSE_INVALID")).andExpect(jsonPath("$.result").doesNotExist());
    }

    @Test
    void unexpectedErrorsBecomeAGenericCodeNotAStackTrace() throws Exception {
        fake.behaviour = file -> { throw new IllegalStateException("secret-detail-9876"); };
        String id = uploadAs("operator");
        startOcr(id, "operator");
        awaitStatus(id, "OCR_FAILED");
        mockMvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer("operator")))
                .andExpect(jsonPath("$.errorCode").value("OCR_INTERNAL_ERROR")).andExpect(content().string(not(containsString("9876"))));
    }

    // ---- existing upload behaviour is untouched ---------------------------------------------------

    @Test
    void uploadStillReturnsUploadedAndDoesNotStartOcr() throws Exception {
        String id = uploadAs("operator");
        assertThat(chequeRepository.findById(UUID.fromString(id)).orElseThrow().getStatus()).isEqualTo("UPLOADED");
        mockMvc.perform(get("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer("operator")))
                .andExpect(jsonPath("$.status").value("UPLOADED")).andExpect(jsonPath("$.result").doesNotExist());
        assertThat(fake.calls.get()).isZero();
    }

    // ---- helpers ---------------------------------------------------------------------------------

    private org.springframework.test.web.servlet.ResultActions startOcr(String id, String role) throws Exception {
        return mockMvc.perform(post("/api/v1/cheques/" + id + "/ocr").header("Authorization", bearer(role)));
    }

    private void awaitStatus(String id, String expected) throws Exception {
        String last = "";
        for (int i = 0; i < 100; i++) {
            last = chequeRepository.findById(UUID.fromString(id)).orElseThrow().getStatus();
            if (last.equals(expected)) return;
            Thread.sleep(50);
        }
        throw new AssertionError("expected " + expected + " but was " + last);
    }

    private String uploadAs(String role) throws Exception {
        String body = mockMvc.perform(multipart("/api/v1/cheques").file(new MockMultipartFile("file", "scan.png", "image/png", png())).header("Authorization", bearer(role)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("chequeId").asString();
    }

    private String bearer(String role) throws Exception {
        String body = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + role + ".demo@massmutual.test\",\"password\":\"Massmutual@123\"}"))
                .andReturn().getResponse().getContentAsString();
        return "Bearer " + objectMapper.readTree(body).get("accessToken").asString();
    }

    private static byte[] png() throws Exception {
        BufferedImage img = new BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 400; x++) for (int y = 0; y < 200; y++) img.setRGB(x, y, (x * 31 + y * 17) * 2654435 & 0xFFFFFF);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static String sha(byte[] d) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(d)); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static String ocrJson(String sha, boolean review, String reason) {
        return com.massmutual.cheque.ocr.OcrTestSupport.valid(sha, review, reason);
    }
}
