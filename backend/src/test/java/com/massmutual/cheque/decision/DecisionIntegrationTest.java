package com.massmutual.cheque.decision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.fraud.FraudFindingRepository;
import com.massmutual.cheque.fraud.FraudModuleResultRepository;
import com.massmutual.cheque.fraud.FraudRunRepository;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** M8 with the engine switched on for the test only (the shipped configuration keeps it off). Stored rows are seeded directly; nothing is analysed. */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.decision.enabled=true")
class DecisionIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques; @Autowired ChequeFieldConfirmationRepository confirmations;
    @Autowired ValidationRunRepository m5Runs; @Autowired ValidationResultRepository m5Results; @Autowired FraudRunRepository fraudRuns; @Autowired FraudModuleResultRepository fraudModules;
    @Autowired FraudFindingRepository fraudFindings; @Autowired DecisionRunRepository decisions; @Autowired AuditLogRepository audit; @Autowired OcrExtractionRepository extractions; @Autowired PasswordEncoder encoder;
    DecisionTestSupport t;

    @BeforeEach
    void setUp() { t = new DecisionTestSupport(mvc, mapper, users, cheques, confirmations, m5Runs, m5Results, fraudRuns, fraudModules, fraudFindings, decisions, audit, extractions, encoder); t.seedUsers(); }

    @AfterEach
    void tearDown() { t.clean(); }

    private JsonNode body(org.springframework.test.web.servlet.ResultActions r) throws Exception { return mapper.readTree(r.andReturn().getResponse().getContentAsString()); }

    @Test
    void withNoStoredEvidenceTheRecommendationIsManualReviewAndNothingIsTriggered() throws Exception {
        UUID id = t.cheque();
        JsonNode d = body(mvc.perform(post("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer"))).andExpect(status().isOk()));
        assertThat(d.get("recommendation").asString()).isEqualTo("MANUAL_REVIEW");
        assertThat(d.get("riskCategory").asString()).isEqualTo("NOT_ASSESSABLE");
        assertThat(d.get("decisionMode").asString()).isEqualTo("RECOMMENDATION_ONLY");
        assertThat(d.get("evidenceStatus").get("m5").asString()).isEqualTo("MISSING");   // evidence status is separate from the recommendation
        assertThat(d.get("evidenceStatus").get("fraud").asString()).isEqualTo("MISSING");
        assertThat(d.toString()).contains("M5_NOT_RUN", "FRAUD_NOT_RUN");
        assertThat(m5Runs.count()).isZero();     // M8 never starts an M5 or M6 analysis
        assertThat(fraudRuns.count()).isZero();
    }

    @Test
    void withNoApprovalPolicySwitchedOnEvenCleanEvidenceGoesToReviewAndTheRunIsAppendOnly() throws Exception {
        UUID id = t.cheque();
        for (String f : new String[] {"ACCOUNT_NUMBER", "PAYEE_NAME", "CHEQUE_DATE", "AMOUNT"}) t.confirm(id, f);   // confirmed BEFORE the M5 run, so M5 is fresh
        Thread.sleep(20);
        UUID m5 = t.m5(id, false);
        t.fraud(id, m5, "NONE_RAISED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED");
        JsonNode one = body(mvc.perform(post("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer"))).andExpect(status().isOk()));
        assertThat(one.get("recommendation").asString()).isEqualTo("MANUAL_REVIEW");
        assertThat(one.toString()).contains("APPROVAL_POLICY_NOT_CONFIRMED", "MODULE_DISABLED").doesNotContain("NO_FRAUD_MODULE_ASSESSED");  // B-4: no module required; the shipped approval policy is not switched on
        assertThat(one.get("runNumber").asInt()).isEqualTo(1);
        DecisionRun first = decisions.findFirstByChequeIdOrderByRunNumberDesc(id).orElseThrow();
        JsonNode two = body(mvc.perform(post("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer"))).andExpect(status().isOk()));
        assertThat(two.get("runNumber").asInt()).isEqualTo(2);
        assertThat(decisions.count()).isEqualTo(2);
        assertThat(decisions.findById(first.getId()).orElseThrow().getReasons()).isEqualTo(first.getReasons()); // the first row was not changed
        assertThat(first.getPolicyVersion()).isEqualTo("m8.policy.b1-b5-defaults");
        assertThat(first.getPolicyConfigHash()).hasSize(64);
        assertThat(first.getInputsSnapshot()).contains("m5RunId").doesNotContain("TEST VALUE"); // statuses and ids only, never confirmed values
    }

    @Test
    void aConfirmedCriticalFailureIsBlockedButStillOnlyAReviewRecommendationUnderTheShippedPolicy() throws Exception {
        UUID id = t.cheque();
        UUID m5 = t.m5(id, true);
        t.fraud(id, m5, "NONE_RAISED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED");
        JsonNode d = body(mvc.perform(post("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer"))).andExpect(status().isOk()));
        assertThat(d.get("riskCategory").asString()).isEqualTo("BLOCKED");
        assertThat(d.get("recommendation").asString()).isEqualTo("MANUAL_REVIEW");
        assertThat(d.toString()).contains("M5_CRITICAL_FAILURE", "ACCOUNT_CLOSED", "m5.rule:ACCOUNT_STATUS"); // reason code and evidence reference preserved
    }

    @Test
    void anOperatorCannotComputeOrReadDecisionDetailButSeesANeutralStatus() throws Exception {
        UUID id = t.cheque();
        String op = t.token("operator");
        mvc.perform(post("/api/v1/cheques/" + id + "/decision").header("Authorization", op)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/cheques/" + id + "/decision").header("Authorization", op)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/cheques/" + id + "/decision/history").header("Authorization", op)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/cheques/" + id + "/decision")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/cheques/" + id + "/decision")).andExpect(status().isUnauthorized());
        JsonNode r = body(mvc.perform(get("/api/v1/cheques/" + id + "/decision-referral").header("Authorization", op)).andExpect(status().isOk()));
        assertThat(r.get("status").asString()).isEqualTo("NOT_ANALYSED");
        mvc.perform(post("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer"))).andExpect(status().isOk());
        JsonNode after = body(mvc.perform(get("/api/v1/cheques/" + id + "/decision-referral").header("Authorization", op)).andExpect(status().isOk()));
        assertThat(after.get("status").asString()).isEqualTo("REFERRED_FOR_REVIEW");
        assertThat(after.propertyNames()).containsExactlyInAnyOrder("chequeId", "status");   // nothing about reasons, categories or evidence
    }

    @Test
    void creationAndEveryViewAreAuditedWithoutValues() throws Exception {
        UUID id = t.cheque();
        mvc.perform(post("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer"))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer"))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/cheques/" + id + "/decision/history").header("Authorization", t.token("admin"))).andExpect(status().isOk());
        var rows = audit.findAll().stream().filter(a -> a.getEntityId().equals(id)).map(AuditLog::getAction).toList();
        assertThat(rows).contains("DECISION_COMPUTED", "DECISION_VIEWED");
        assertThat(rows.stream().filter(a -> a.equals("DECISION_VIEWED")).count()).isEqualTo(2);
    }

    @Test
    void aNewerConfirmationMakesTheLatestDecisionStale() throws Exception {
        UUID id = t.cheque();
        mvc.perform(post("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer"))).andExpect(status().isOk());
        assertThat(body(mvc.perform(get("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer")))).get("stale").asBoolean()).isFalse();
        t.confirm(id, "PAYEE_NAME");
        assertThat(body(mvc.perform(get("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer")))).get("stale").asBoolean()).isTrue();
    }

    @org.springframework.beans.factory.annotation.Autowired org.springframework.transaction.PlatformTransactionManager tx;

    @Test
    void m9RefusesANoConcernOutcomeWhileTheLatestDecisionIsStale() throws Exception {
        UUID id = t.cheque();
        new org.springframework.transaction.support.TransactionTemplate(tx).executeWithoutResult(x -> { cheques.claimForOcr(id, java.time.OffsetDateTime.now(), java.time.OffsetDateTime.now().minusMinutes(5)); cheques.finishOcr(id, "OCR_COMPLETED"); });
        mvc.perform(post("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer"))).andExpect(status().isOk());
        String caseId = body(mvc.perform(post("/api/v1/manual-review/cheques/" + id + "/case").header("Authorization", t.token("operator")))).get("caseId").asString();
        mvc.perform(post("/api/v1/manual-review/cases/" + caseId + "/claim").header("Authorization", t.token("reviewer"))).andExpect(status().isOk());
        String fresh = mvc.perform(post("/api/v1/manual-review/cases/" + caseId + "/complete").header("Authorization", t.token("reviewer")).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"outcome\":\"REVIEWED_NO_CONCERN\"}")).andReturn().getResponse().getContentAsString();
        assertThat(fresh).doesNotContain("DECISION_STALE"); // a current decision is not what blocks it
        t.confirm(id, "PAYEE_NAME"); // a newer confirmation: the stored recommendation is now stale
        String stale = mvc.perform(post("/api/v1/manual-review/cases/" + caseId + "/complete").header("Authorization", t.token("reviewer")).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"outcome\":\"REVIEWED_NO_CONCERN\"}")).andExpect(status().isConflict()).andReturn().getResponse().getContentAsString();
        assertThat(stale).contains("REVIEW_PRECONDITIONS_NOT_MET").contains("DECISION_STALE");
        var detailRes = mvc.perform(get("/api/v1/manual-review/cases/" + caseId).header("Authorization", t.token("reviewer"))).andReturn().getResponse();
        var detail = mapper.readTree(detailRes.getContentAsString()); assertThat(detailRes.getStatus()).as(detailRes.getContentAsString()).isEqualTo(200);
        assertThat(detail.get("freshness").get("decisionFresh").asBoolean()).isFalse();
        assertThat(detail.get("freshness").get("noConcernAllowed").asBoolean()).isFalse();
    }

    @Test
    void theApiNeverExposesAScoreProbabilityOrConfidence() throws Exception {
        UUID id = t.cheque();
        UUID m5 = t.m5(id, false);
        t.fraud(id, m5, "ELEVATED", "COMPLETED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED");
        String json = mvc.perform(post("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer"))).andReturn().getResponse().getContentAsString().toLowerCase();
        for (String word : new String[] {"\"score\"", "probab", "\"confidence\"", "\"weight\"", "compositerisk", "fraudscore"}) assertThat(json).as(word).doesNotContain(word);
    }

    @Test
    void b1ComputingARecommendationChangesNothingAboutTheChequeOrUpstreamRuns() throws Exception {
        UUID id = t.cheque();
        UUID m5 = t.m5(id, true);
        t.fraud(id, m5, "HIGH", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED");
        var before = cheques.findById(id).orElseThrow();
        String statusBefore = before.getStatus().toString();
        long m5Before = m5Runs.count(), fraudBefore = fraudRuns.count(), confBefore = confirmations.count();
        mvc.perform(post("/api/v1/cheques/" + id + "/decision").header("Authorization", t.token("reviewer"))).andExpect(status().isOk());
        assertThat(cheques.findById(id).orElseThrow().getStatus().toString()).as("no payment, rejection or processing action: the cheque status is untouched").isEqualTo(statusBefore);
        assertThat(m5Runs.count()).isEqualTo(m5Before);
        assertThat(fraudRuns.count()).isEqualTo(fraudBefore);
        assertThat(confirmations.count()).isEqualTo(confBefore);
        assertThat(decisions.findFirstByChequeIdOrderByRunNumberDesc(id).orElseThrow().getDecisionMode()).isEqualTo("RECOMMENDATION_ONLY");
    }

    @Test
    void anUnknownChequeIs404() throws Exception {
        mvc.perform(post("/api/v1/cheques/" + UUID.randomUUID() + "/decision").header("Authorization", t.token("reviewer"))).andExpect(status().isNotFound());
    }
}
