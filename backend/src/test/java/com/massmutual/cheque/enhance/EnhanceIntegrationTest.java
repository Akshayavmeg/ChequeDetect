package com.massmutual.cheque.enhance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.enhance.EnhanceTestSupport.FakeClient;
import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.ocr.OcrClientException;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.storage.FileStorageService;
import java.util.List;
import java.util.Map;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The experimental enhancement ENABLED (development; preprocessing and Tesseract stay off), through the real security chain, with a scripted service (no inference). */
@SpringBootTest(properties = {"app.ocr.enhance.enabled=true", "app.ocr.enhance.base-url=http://localhost:1", "app.ocr.enhance.api-key=test-key"})
@AutoConfigureMockMvc
@Import(EnhanceIntegrationTest.Fake.class)
class EnhanceIntegrationTest {
    @TestConfiguration
    static class Fake {
        @Bean @Primary FakeClient fakeEnhanceClient() { return new FakeClient(); }
    }

    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques; @Autowired OcrExtractionRepository extractions;
    @Autowired ChequeFieldConfirmationRepository confirmations; @Autowired AuditLogRepository audit; @Autowired PasswordEncoder encoder; @Autowired PlatformTransactionManager tx;
    @Autowired FileStorageService storage; @Autowired FakeClient fake;
    EnhanceTestSupport t; String operator, reviewer;

    @BeforeEach
    void setUp() throws Exception {
        t = new EnhanceTestSupport(mvc, mapper, users, cheques, extractions, confirmations, audit, encoder, tx, storage);
        t.seedUsers();
        operator = t.token("operator"); reviewer = t.token("reviewer");
        fake.calls.set(0);
        fake.behaviour = file -> t.json(t.response(EnhanceTestSupport.sha(file), "RANKED"));
    }

    @AfterEach
    void tearDown() { t.clean(); }

    JsonNode run(UUID id, String token, int expect) throws Exception {
        return mapper.readTree(mvc.perform(post("/api/v1/cheques/" + id + "/ocr-enhancement").header("Authorization", token)).andExpect(status().is(expect)).andReturn().getResponse().getContentAsString());
    }

    JsonNode pick(UUID id, String token, Map<String, Object> body, int expect) throws Exception {
        return mapper.readTree(mvc.perform(post("/api/v1/cheques/" + id + "/ocr-enhancement/payee-selection").header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(t.json(body)))
                .andExpect(status().is(expect)).andReturn().getResponse().getContentAsString());
    }

    JsonNode latest(UUID id) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/ocr-enhancement").header("Authorization", reviewer)).andReturn().getResponse().getContentAsString());
    }

    @Test
    void statusShowsOnlyTheOriginalVariantAndNoTesseractWhileTheOptionalFlagsAreOff() throws Exception {
        JsonNode s = mapper.readTree(mvc.perform(get("/api/v1/ocr-enhancement/status").header("Authorization", reviewer)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(s.get("enabled").asBoolean()).isTrue();
        assertThat(s.get("preprocessingEnabled").asBoolean()).isFalse();
        assertThat(s.get("tesseractEnabled").asBoolean()).isFalse();
        assertThat(s.get("variants").get(0).asString()).isEqualTo("original");
        assertThat(s.get("variants").size()).isEqualTo(1);
    }

    @Test
    void theStandardOcrMustBeCompletedFirst() throws Exception {
        UUID id = t.cheque(false);
        assertThat(run(id, operator, 409).get("errorCode").asString()).isEqualTo("OCR_NOT_COMPLETED");
        assertThat(fake.calls.get()).isZero();
    }

    @Test
    void aRunAsksOnlyForTheOriginalAndNoTesseractStoresTheRawResultAndConfirmsNothing() throws Exception {
        UUID id = t.cheque(true);
        String productionBefore = extractions.findByChequeId(id).orElseThrow().getPayload();
        JsonNode r = run(id, operator, 200);
        assertThat(fake.lastVariants).containsExactly("original");
        assertThat(fake.lastTesseract).isFalse();
        assertThat(r.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(r.get("result").get("payee").get("candidates").get(0).get("text").asString()).isEqualTo("Candidate One");
        assertThat(r.get("result").get("payee").get("candidates").get(0).get("rankingScore").asDouble()).isEqualTo(0.81);
        assertThat(confirmations.count()).isZero(); // nothing is selected or confirmed automatically, whatever the score
        assertThat(extractions.findByChequeId(id).orElseThrow().getPayload()).isEqualTo(productionBefore); // the production OCR record is untouched
        AuditLog a = audit.findAll().stream().filter(x -> x.getAction().equals("OCR_ENHANCEMENT_RUN")).findFirst().orElseThrow();
        JsonNode meta = mapper.readTree(a.getNewValue());
        assertThat(meta.get("decision").asString()).isEqualTo("RANKED");
        assertThat(a.getNewValue()).doesNotContain("Candidate One"); // the audit row holds a path, hash and counts, never values
        byte[] stored = storage.read(meta.get("file").asString());
        assertThat(EnhanceTestSupport.sha(stored)).isEqualTo(meta.get("sha256").asString());
        assertThat(mapper.readTree(new String(stored)).get("payee").get("candidates").size()).isEqualTo(2); // the full raw result is preserved on disk
        JsonNode again = latest(id);
        assertThat(again.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(again.get("result")).isEqualTo(r.get("result"));
    }

    @Test
    void anOperatorPicksACandidateThroughTheExistingConfirmationWorkflow() throws Exception {
        UUID id = t.cheque(true);
        JsonNode r = run(id, operator, 200);
        JsonNode state = pick(id, operator, Map.of("runId", r.get("runId").asString(), "rank", 1, "expectedVersion", 0), 200);
        assertThat(state.get("current").get("value").asString()).isEqualTo("Candidate One");
        assertThat(state.get("current").get("status").asString()).isEqualTo("CORRECTED");
        assertThat(state.get("ocr").get("value").asString()).isEqualTo("Production Payee"); // the production reading is preserved beside the confirmation
        List<AuditLog> sel = audit.findAll().stream().filter(x -> x.getAction().equals("OCR_ENHANCEMENT_PAYEE_SELECTED")).toList();
        assertThat(sel).hasSize(1);
        assertThat(sel.get(0).getNewValue()).doesNotContain("Candidate One").contains("\"rank\":1");
        assertThat(audit.findAll()).extracting(AuditLog::getAction).contains("FIELD_CORRECTED");
    }

    @Test
    void selectionIsRefusedForAStaleRunAMissingCandidateAWrongVersionAndAReviewer() throws Exception {
        UUID id = t.cheque(true);
        JsonNode first = run(id, operator, 200);
        JsonNode second = run(id, operator, 200);
        assertThat(pick(id, operator, Map.of("runId", first.get("runId").asString(), "rank", 1, "expectedVersion", 0), 409).get("errorCode").asString()).isEqualTo("ENHANCE_RUN_STALE");
        assertThat(pick(id, operator, Map.of("runId", second.get("runId").asString(), "rank", 9, "expectedVersion", 0), 409).get("errorCode").asString()).isEqualTo("ENHANCE_CANDIDATE_NOT_FOUND");
        assertThat(pick(id, operator, Map.of("runId", second.get("runId").asString(), "rank", 1, "expectedVersion", 4), 409).get("errorCode").asString()).isEqualTo("CONFIRMATION_CONFLICT");
        pick(id, reviewer, Map.of("runId", second.get("runId").asString(), "rank", 1, "expectedVersion", 0), 403);
        assertThat(confirmations.count()).isZero();
    }

    @Test
    void aReviewerCanReadButNotRun() throws Exception {
        UUID id = t.cheque(true);
        run(id, operator, 200);
        mvc.perform(post("/api/v1/cheques/" + id + "/ocr-enhancement").header("Authorization", reviewer)).andExpect(status().isForbidden());
        assertThat(latest(id).get("status").asString()).isEqualTo("COMPLETED");
        mvc.perform(get("/api/v1/cheques/" + id + "/ocr-enhancement")).andExpect(status().isUnauthorized());
    }

    @Test
    void anAmbiguousResultIsStoredAsIsAndStillSelectsNothingByItself() throws Exception {
        fake.behaviour = file -> t.json(t.response(EnhanceTestSupport.sha(file), "NEEDS_MANUAL_REVIEW"));
        UUID id = t.cheque(true);
        JsonNode r = run(id, operator, 200);
        assertThat(r.get("result").get("payee").get("decision").asString()).isEqualTo("NEEDS_MANUAL_REVIEW");
        assertThat(r.get("result").get("payee").get("reasons").get(0).asString()).isEqualTo("AMBIGUOUS_TOP_CANDIDATES");
        assertThat(confirmations.count()).isZero();
    }

    @Test
    void aBadServiceResponseIsRejectedAndRecordedAsFailed() throws Exception {
        UUID id = t.cheque(true);
        fake.behaviour = f -> t.json(t.response("f".repeat(64), "RANKED")); // another file's result
        assertThat(run(id, operator, 502).get("errorCode").asString()).isEqualTo("ENHANCE_FAILED");
        fake.behaviour = f -> { var m = t.response(EnhanceTestSupport.sha(f), "RANKED"); m.put("approved", true); return t.json(m); }; // an unknown, decision-like key
        run(id, operator, 502);
        fake.behaviour = f -> { var m = t.response(EnhanceTestSupport.sha(f), "RANKED"); ((Map<String, Object>) ((List<Object>) ((Map<String, Object>) m.get("payee")).get("candidates")).get(0)).put("rankingScore", 1.7); return t.json(m); };
        run(id, operator, 502);
        fake.behaviour = f -> { throw new OcrClientException("ENHANCE_SERVICE_UNAVAILABLE"); };
        run(id, operator, 502);
        assertThat(audit.findAll().stream().filter(x -> x.getAction().equals("OCR_ENHANCEMENT_FAILED")).count()).isEqualTo(4);
        assertThat(audit.findAll()).extracting(AuditLog::getAction).doesNotContain("OCR_ENHANCEMENT_RUN");
        assertThat(latest(id).get("status").asString()).isEqualTo("FAILED");
        assertThat(extractions.findByChequeId(id).orElseThrow().getPayload()).isEqualTo(t.production());
    }

    @Test
    void aChangedStoredRecordIsRefused() throws Exception {
        UUID id = t.cheque(true);
        run(id, operator, 200);
        AuditLog a = audit.findAll().stream().filter(x -> x.getAction().equals("OCR_ENHANCEMENT_RUN")).findFirst().orElseThrow();
        java.nio.file.Files.write(java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "cheque-upload-tests", mapper.readTree(a.getNewValue()).get("file").asString()), "{}".getBytes());
        mvc.perform(get("/api/v1/cheques/" + id + "/ocr-enhancement").header("Authorization", reviewer)).andExpect(status().isInternalServerError());
    }
}
