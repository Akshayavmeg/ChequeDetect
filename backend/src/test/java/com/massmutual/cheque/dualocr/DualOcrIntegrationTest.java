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

/** The experimental workflow ENABLED (development), through the real security chain, with a scripted OCR service (no inference). */
@SpringBootTest(properties = {"app.ocr.dual.enabled=true", "app.ocr.dual.base-url=http://localhost:1", "app.ocr.dual.api-key=test-key"})
@AutoConfigureMockMvc
@Import(DualOcrIntegrationTest.Fake.class)
class DualOcrIntegrationTest {
    @TestConfiguration
    static class Fake {
        @Bean @Primary FakeClient fakeDualClient() { return new FakeClient(); }
    }

    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques; @Autowired OcrExtractionRepository extractions;
    @Autowired ChequeFieldConfirmationRepository confirmations; @Autowired AuditLogRepository audit; @Autowired PasswordEncoder encoder; @Autowired PlatformTransactionManager tx;
    @Autowired FileStorageService storage; @Autowired DualOcrRunRepository runs; @Autowired DualOcrResultRepository results; @Autowired DualOcrSelectionRepository selections;
    @Autowired FakeClient fake;
    DualOcrTestSupport t; String operator, reviewer;

    @BeforeEach
    void setUp() throws Exception {
        t = new DualOcrTestSupport(mvc, mapper, users, cheques, extractions, confirmations, audit, encoder, tx, storage, runs, results, selections);
        t.seedUsers();
        operator = t.token("operator"); reviewer = t.token("reviewer");
        fake.calls.set(0);
        fake.behaviour = file -> t.json(t.response(DualOcrTestSupport.sha(file)));
    }

    @AfterEach
    void tearDown() { t.clean(); }

    JsonNode run(UUID id, String token, int expect) throws Exception {
        return mapper.readTree(mvc.perform(post("/api/v1/cheques/" + id + "/dual-ocr").header("Authorization", token)).andExpect(status().is(expect)).andReturn().getResponse().getContentAsString());
    }

    JsonNode select(UUID id, String token, Map<String, Object> body, int expect) throws Exception {
        return mapper.readTree(mvc.perform(post("/api/v1/cheques/" + id + "/dual-ocr/selections").header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(t.json(body)))
                .andExpect(status().is(expect)).andReturn().getResponse().getContentAsString());
    }

    Map<String, Object> pick(JsonNode run, String field, String source, int version) { return Map.of("runId", run.get("runId").asString(), "field", field, "source", source, "expectedVersion", version); }

    @Test
    void statusReportsEnabledAndTheArchitecture() throws Exception {
        JsonNode s = mapper.readTree(mvc.perform(get("/api/v1/dual-ocr/status").header("Authorization", reviewer)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(s.get("enabled").asBoolean()).isTrue();
        assertThat(s.get("architecture").asString()).isEqualTo("SHARED_V5_DETECTION");
    }

    @Test
    void theStandardOcrMustBeCompletedFirst() throws Exception {
        UUID id = t.cheque(false);
        assertThat(run(id, operator, 409).get("errorCode").asString()).isEqualTo("OCR_NOT_COMPLETED");
        assertThat(fake.calls.get()).isZero();
        assertThat(runs.count()).isZero();
    }

    @Test
    void runStoresBothOutputsIndependentlyWithTheirModelIdentityAndLeavesProductionOcrUntouched() throws Exception {
        UUID id = t.cheque(true);
        String productionBefore = extractions.findByChequeId(id).orElseThrow().getPayload();
        JsonNode r = run(id, operator, 200);
        assertThat(r.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(r.get("baseline").get("extraction").get("fields").get("payeeName").get("value").asString()).isEqualTo("Baseline Payee");
        assertThat(r.get("candidate").get("extraction").get("fields").get("payeeName").get("value").asString()).isEqualTo("Candidate Payee");
        assertThat(r.get("baseline").get("extraction").get("fields").get("payeeName").get("confidence").asDouble()).isEqualTo(0.60); // each keeps its own score
        assertThat(r.get("candidate").get("extraction").get("fields").get("payeeName").get("confidence").asDouble()).isEqualTo(0.95);
        assertThat(r.get("baseline").get("model").get("recogniser").asString()).isEqualTo("PP-OCRv5_mobile_rec");
        assertThat(r.get("candidate").get("model").get("recogniser").asString()).isEqualTo("PP-OCRv6_small_rec");
        assertThat(r.get("candidate").get("model").get("recogniserSha256").asString()).isEqualTo("c".repeat(64));
        assertThat(r.get("candidate").get("model").get("version").asString()).startsWith("paddleocr 3.7.0");
        assertThat(r.get("candidate").get("model").get("note").asString()).contains("upstream commit");
        assertThat(r.has("merged") || r.has("recommended") || r.has("selected")).isFalse(); // nothing merged, ranked or chosen by the system
        assertThat(results.findAll()).extracting(DualOcrResult::getRole).containsExactlyInAnyOrder("BASELINE", "CANDIDATE");
        assertThat(extractions.findByChequeId(id).orElseThrow().getPayload()).isEqualTo(productionBefore); // the production record is byte-for-byte what it was
        assertThat(confirmations.count()).isZero(); // nothing is selected until an operator acts, even though the candidate's confidence is higher
        assertThat(audit.findAll()).extracting(a -> a.getAction()).contains("DUAL_OCR_COMPARED");
        assertThat(mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/dual-ocr").header("Authorization", reviewer)).andReturn().getResponse().getContentAsString()).get("runNumber").asInt()).isEqualTo(1);
    }

    @Test
    void anOperatorSelectsTheCandidateValueThroughTheExistingConfirmationWorkflow() throws Exception {
        UUID id = t.cheque(true);
        JsonNode r = run(id, operator, 200);
        JsonNode state = select(id, operator, pick(r, "PAYEE_NAME", "CANDIDATE", 0), 200);
        assertThat(state.get("current").get("value").asString()).isEqualTo("Candidate Payee");
        assertThat(state.get("current").get("status").asString()).isEqualTo("CORRECTED");
        assertThat(state.get("ocr").get("value").asString()).isEqualTo("Production Payee"); // the production OCR snapshot is preserved beside the confirmation
        var sel = selections.findAll();
        assertThat(sel).hasSize(1);
        assertThat(sel.get(0).getSource()).isEqualTo("CANDIDATE");
        assertThat(sel.get(0).getConfirmationVersion()).isEqualTo(1);
        assertThat(audit.findAll()).extracting(a -> a.getAction()).contains("DUAL_OCR_VALUE_SELECTED", "FIELD_CORRECTED");
        assertThat(results.findAll()).hasSize(2); // the original outputs are still there, unmodified
        JsonNode again = mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/dual-ocr").header("Authorization", reviewer)).andReturn().getResponse().getContentAsString());
        assertThat(again.get("selections").get(0).get("source").asString()).isEqualTo("CANDIDATE");
    }

    @Test
    void baselineAndManualPicksWorkAndKeepVersioning() throws Exception {
        UUID id = t.cheque(true);
        JsonNode r = run(id, operator, 200);
        assertThat(select(id, operator, pick(r, "ACCOUNT_NUMBER", "BASELINE", 0), 200).get("current").get("value").asString()).isEqualTo("999900000001");
        Map<String, Object> manual = new java.util.HashMap<>(pick(r, "ACCOUNT_NUMBER", "MANUAL", 1));
        manual.put("value", "999900000003");
        JsonNode v2 = select(id, operator, manual, 200);
        assertThat(v2.get("current").get("version").asInt()).isEqualTo(2);
        assertThat(selections.findAll()).extracting(DualOcrSelection::getSource).containsExactlyInAnyOrder("BASELINE", "MANUAL");
    }

    @Test
    void aWrongVersionIsAConflictAndRecordsNothing() throws Exception {
        UUID id = t.cheque(true);
        JsonNode r = run(id, operator, 200);
        select(id, operator, pick(r, "PAYEE_NAME", "CANDIDATE", 5), 409);
        assertThat(selections.count()).isZero();
        assertThat(confirmations.count()).isZero();
    }

    @Test
    void aModelThatReadNothingCannotBeSelectedAndAnInvalidValueIsRefused() throws Exception {
        UUID id = t.cheque(true);
        JsonNode r = run(id, operator, 200); // the candidate read no amount
        assertThat(select(id, operator, pick(r, "AMOUNT", "CANDIDATE", 0), 409).get("errorCode").asString()).isEqualTo("NO_VALUE_FROM_SOURCE");
        Map<String, Object> bad = new java.util.HashMap<>(pick(r, "AMOUNT", "MANUAL", 0));
        bad.put("value", "1,500");
        assertThat(select(id, operator, bad, 400).get("errorCode").asString()).isEqualTo("CONFIRMATION_VALUE_INVALID");
        assertThat(select(id, operator, pick(r, "EXPECTED_PAYEE", "BASELINE", 0), 400).get("errorCode").asString()).isEqualTo("DUAL_OCR_REQUEST_INVALID");
        assertThat(selections.count()).isZero();
    }

    @Test
    void onlyTheLatestRunCanBeUsed() throws Exception {
        UUID id = t.cheque(true);
        JsonNode first = run(id, operator, 200);
        JsonNode second = run(id, operator, 200);
        assertThat(second.get("runNumber").asInt()).isEqualTo(2);
        assertThat(select(id, operator, pick(first, "PAYEE_NAME", "BASELINE", 0), 409).get("errorCode").asString()).isEqualTo("DUAL_OCR_RUN_STALE");
        select(id, operator, pick(second, "PAYEE_NAME", "BASELINE", 0), 200);
    }

    @Test
    void aReviewerCanReadButNotRunOrSelect() throws Exception {
        UUID id = t.cheque(true);
        JsonNode r = run(id, operator, 200);
        mvc.perform(post("/api/v1/cheques/" + id + "/dual-ocr").header("Authorization", reviewer)).andExpect(status().isForbidden());
        select(id, reviewer, pick(r, "PAYEE_NAME", "BASELINE", 0), 403);
        mvc.perform(get("/api/v1/cheques/" + id + "/dual-ocr")).andExpect(status().isUnauthorized());
    }

    @Test
    void aBadServiceResponseIsRejectedAndRecordedAsFailedWithoutStoringOutputs() throws Exception {
        UUID id = t.cheque(true);
        java.util.function.Consumer<java.util.function.Function<byte[], String>> script = b -> fake.behaviour = b;
        script.accept(f -> t.json(t.response("f".repeat(64)))); // belongs to another file
        assertThat(run(id, operator, 502).get("errorCode").asString()).isEqualTo("DUAL_OCR_FAILED");
        script.accept(f -> { var r = t.response(DualOcrTestSupport.sha(f)); r.put("decision", "APPROVE"); return t.json(r); }); // a decision-like key
        run(id, operator, 502);
        script.accept(f -> { // the two sides disagree about where the regions are
            var r = t.response(DualOcrTestSupport.sha(f));
            r.put("candidate", t.extraction(DualOcrTestSupport.sha(f), "ppocrv6-small-rec-shared-detection", DualOcrTestSupport.fields("X Name", 0.9, "999900000002", null, "2026-11-21"), List.of(List.of(9, 9, 20, 20), List.of(5, 60, 90, 80))));
            return t.json(r);
        });
        run(id, operator, 502);
        script.accept(f -> { throw DualOcrTestSupport.fail("DUAL_SERVICE_UNAVAILABLE"); });
        run(id, operator, 502);
        assertThat(results.count()).isZero();
        assertThat(runs.findAll()).hasSize(4).allMatch(x -> x.getStatus().equals("FAILED"));
        assertThat(audit.findAll()).extracting(a -> a.getAction()).contains("DUAL_OCR_FAILED");
        assertThat(mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/dual-ocr").header("Authorization", reviewer)).andReturn().getResponse().getContentAsString()).get("status").asString()).isEqualTo("FAILED");
        assertThat(extractions.findByChequeId(id).orElseThrow().getPayload()).isEqualTo(t.production()); // production OCR still intact
    }
}
