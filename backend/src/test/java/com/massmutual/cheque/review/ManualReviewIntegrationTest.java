package com.massmutual.cheque.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.OcrExtraction;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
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

/** M9 manual review, through the real security chain. Invented generic values only; no cheque image exists in these tests. */
@SpringBootTest
@AutoConfigureMockMvc
class ManualReviewIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques; @Autowired OcrExtractionRepository extractions;
    @Autowired ChequeFieldConfirmationRepository confirmations; @Autowired ValidationRunRepository runs; @Autowired ValidationResultRepository results; @Autowired AuditLogRepository audit;
    @Autowired PasswordEncoder encoder; @Autowired PlatformTransactionManager tx; @Autowired ManualReviewCaseRepository cases; @Autowired ManualReviewEventRepository events;
    String operator, reviewer, reviewer2, admin;

    @BeforeEach
    void setUp() throws Exception {
        clean();
        for (Role r : Role.values()) users.save(new User(r.name().toLowerCase() + ".demo", r.name().toLowerCase() + ".demo@massmutual.test", encoder.encode("Massmutual@123"), r));
        users.save(new User("reviewer2.demo", "reviewer2.demo@massmutual.test", encoder.encode("Massmutual@123"), Role.REVIEWER));
        operator = token("operator.demo"); reviewer = token("reviewer.demo"); reviewer2 = token("reviewer2.demo"); admin = token("admin.demo");
    }

    @AfterEach
    void clean() { events.deleteAll(); cases.deleteAll(); results.deleteAll(); runs.deleteAll(); confirmations.deleteAll(); extractions.deleteAll(); cheques.deleteAll(); audit.deleteAll(); users.deleteAll(); }

    String token(String name) throws Exception {
        return "Bearer " + mapper.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"" + name + "@massmutual.test\",\"password\":\"Massmutual@123\"}")).andReturn().getResponse().getContentAsString()).get("accessToken").asString();
    }

    UUID cheque(boolean ocr) {
        User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.demo", "operator.demo").orElseThrow();
        Cheque c = cheques.saveAndFlush(new Cheque(u, "test/" + UUID.randomUUID() + ".png", "scan.png", "image/png", 10, UUID.randomUUID().toString().replace("-", "").repeat(2)));
        if (ocr) new TransactionTemplate(tx).executeWithoutResult(s -> {
            cheques.claimForOcr(c.getId(), OffsetDateTime.now(), OffsetDateTime.now().minusMinutes(5)); cheques.finishOcr(c.getId(), "OCR_COMPLETED");
            OcrExtraction e = new OcrExtraction(c.getId());
            e.succeed("paddleocr-ppocrv5-mobile-standard", json(Map.of("engineUsed", "x", "fields", fields(), "manualReview", Map.of("recommended", true, "reasons", List.of("PAYEE_NOT_DETECTED")))), true);
            extractions.save(e);
        });
        return c.getId();
    }

    Map<String, Object> fields() {
        Map<String, Object> f = new java.util.LinkedHashMap<>();
        for (String k : List.of("chequeNumber", "bankName", "ifsc", "accountNumber", "payeeName", "amountNumeric", "amountWords", "chequeDate")) f.put(k, Map.of("value", "", "confidence", 0.5, "status", "NOT_FOUND", "verification", "UNVERIFIED_HEURISTIC"));
        f.replaceAll((k, v) -> Map.of("value", (Object) null == null ? "" : "", "confidence", 0, "status", "NOT_FOUND", "verification", "UNVERIFIED_HEURISTIC"));
        return f;
    }

    String json(Object o) { return mapper.writeValueAsString(o); }

    JsonNode call(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b, String token, Object body, int expect) throws Exception {
        if (token != null) b = b.header("Authorization", token);
        if (body != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json(body));
        String s = mvc.perform(b).andExpect(status().is(expect)).andReturn().getResponse().getContentAsString();
        return s.isBlank() ? null : mapper.readTree(s);
    }

    UUID open(UUID chq, String tok) throws Exception { return UUID.fromString(call(post("/api/v1/manual-review/cheques/" + chq + "/case"), tok, null, 200).get("caseId").asString()); }

    String code(JsonNode n) { return n.get("errorCode").asString(); }

    /** confirms the four required fields and runs a fresh validation (the evidence a no-concern outcome needs) */
    void makeEvidenceFresh(UUID id) throws Exception {
        for (Map.Entry<String, String> e : Map.of("ACCOUNT_NUMBER", "999900000001", "PAYEE_NAME", "Test Payee", "CHEQUE_DATE", "2026-11-20", "AMOUNT", "1500.00").entrySet()) {
            int v = confirmVersion(id, e.getKey());
            call(put("/api/v1/cheques/" + id + "/confirmations/" + e.getKey()), operator, Map.of("action", "CORRECT", "value", e.getValue(), "expectedVersion", v), 200);
        }
        call(post("/api/v1/cheques/" + id + "/validation"), operator, null, 200);
    }

    int confirmVersion(UUID id, String field) throws Exception {
        for (JsonNode f : call(get("/api/v1/cheques/" + id + "/confirmations"), operator, null, 200).get("fields")) if (f.get("field").asString().equals(field)) return f.get("current").isNull() ? 0 : f.get("current").get("version").asInt();
        return 0;
    }

    @Test
    void permissionsOperatorsCanReferButOnlyReviewersAndAdminsWorkTheQueue() throws Exception {
        UUID chq = cheque(true);
        call(get("/api/v1/manual-review/cases"), operator, null, 403);
        call(get("/api/v1/manual-review/cases"), null, null, 401);
        UUID id = open(chq, operator); // an operator can refer a cheque
        call(post("/api/v1/manual-review/cases/" + id + "/claim"), operator, null, 403);
        assertThat(call(get("/api/v1/manual-review/cases?status=PENDING"), reviewer, null, 200)).hasSize(1);
        assertThat(call(post("/api/v1/manual-review/cases/" + id + "/claim"), reviewer, null, 200).get("status").asString()).isEqualTo("IN_REVIEW");
    }

    @Test
    void aCaseNeedsFinishedOcrAndACheuqueHasOnlyOneOpenCase() throws Exception {
        assertThat(code(call(post("/api/v1/manual-review/cheques/" + cheque(false) + "/case"), reviewer, null, 409))).isEqualTo("OCR_NOT_COMPLETED");
        UUID chq = cheque(true);
        open(chq, reviewer);
        assertThat(code(call(post("/api/v1/manual-review/cheques/" + chq + "/case"), operator, null, 409))).isEqualTo("REVIEW_ALREADY_OPEN");
        call(post("/api/v1/manual-review/cheques/" + UUID.randomUUID() + "/case"), reviewer, null, 404);
        assertThat(code(call(post("/api/v1/manual-review/cheques/" + chq + "/case"), reviewer, Map.of("reason", "NOPE"), 400))).isEqualTo("REVIEW_REASON_INVALID");
    }

    @Test
    void claimReleaseAndAssignmentRules() throws Exception {
        UUID id = open(cheque(true), operator);
        call(post("/api/v1/manual-review/cases/" + id + "/claim"), reviewer, null, 200);
        assertThat(code(call(post("/api/v1/manual-review/cases/" + id + "/claim"), reviewer2, null, 409))).isEqualTo("REVIEW_NOT_PENDING");
        assertThat(code(call(post("/api/v1/manual-review/cases/" + id + "/notes"), reviewer2, Map.of("text", "x"), 403))).isEqualTo("REVIEW_NOT_ASSIGNEE");
        call(post("/api/v1/manual-review/cases/" + id + "/release"), reviewer2, null, 403);
        call(post("/api/v1/manual-review/cases/" + id + "/release"), admin, null, 403); // an administrator monitors and assigns; it does not work cases
        call(post("/api/v1/manual-review/cases/" + id + "/release"), reviewer, null, 200); // only the assigned reviewer releases
        assertThat(call(post("/api/v1/manual-review/cases/" + id + "/claim"), reviewer2, null, 200).get("assignedTo").asString()).isEqualTo("reviewer2.demo");
        assertThat(call(get("/api/v1/manual-review/cases?status=IN_REVIEW&mine=true"), reviewer2, null, 200)).hasSize(1);
        assertThat(call(get("/api/v1/manual-review/cases?status=IN_REVIEW&mine=true"), reviewer, null, 200)).isEmpty();
    }

    @Test
    void onlyAnAdministratorCanAssignAndOnlyToAReviewer() throws Exception {
        UUID id = open(cheque(true), operator);
        call(post("/api/v1/manual-review/cases/" + id + "/assign"), reviewer, Map.of("assignee", "reviewer2.demo"), 403);
        assertThat(code(call(post("/api/v1/manual-review/cases/" + id + "/assign"), admin, Map.of("assignee", "operator.demo"), 400))).isEqualTo("ASSIGNEE_INVALID");
        assertThat(code(call(post("/api/v1/manual-review/cases/" + id + "/assign"), admin, Map.of("assignee", "admin.demo"), 400))).isEqualTo("ASSIGNEE_INVALID"); // an administrator never works a case
        JsonNode r = call(post("/api/v1/manual-review/cases/" + id + "/assign"), admin, Map.of("assignee", "reviewer2.demo"), 200);
        assertThat(r.get("status").asString()).isEqualTo("IN_REVIEW");
        assertThat(r.get("assignedTo").asString()).isEqualTo("reviewer2.demo");
        assertThat(call(post("/api/v1/manual-review/cases/" + id + "/assign"), admin, Map.of("assignee", "reviewer.demo"), 200).get("assignedTo").asString()).isEqualTo("reviewer.demo"); // reassign
        call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "ESCALATED"), 200);
        assertThat(code(call(post("/api/v1/manual-review/cases/" + id + "/assign"), admin, Map.of("assignee", "reviewer2.demo"), 409))).isEqualTo("REVIEW_COMPLETED");
    }

    @Test
    void noConcernIsRefusedUntilTheValidationIsFreshTheConfirmationsExistAndNothingIsDisputed() throws Exception {
        UUID chq = cheque(true); UUID id = open(chq, operator);
        call(post("/api/v1/manual-review/cases/" + id + "/claim"), reviewer, null, 200);
        JsonNode r = call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "REVIEWED_NO_CONCERN"), 409);
        assertThat(code(r)).isEqualTo("REVIEW_PRECONDITIONS_NOT_MET");
        assertThat(r.get("message").asString()).contains("VALIDATION_NOT_RUN").contains("CONFIRMATIONS_MISSING");
        makeEvidenceFresh(chq);
        JsonNode d = call(get("/api/v1/manual-review/cases/" + id), reviewer, null, 200);
        assertThat(d.get("freshness").get("validationFresh").asBoolean()).isTrue();
        assertThat(d.get("freshness").get("missingConfirmations")).isEmpty();
        // a dispute blocks it
        call(post("/api/v1/manual-review/cases/" + id + "/disputes"), reviewer, Map.of("field", "payee", "reason", "OCR_DISAGREEMENT"), 200);
        assertThat(call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "REVIEWED_NO_CONCERN"), 409).get("message").asString()).contains("OPEN_FIELD_DISPUTES");
        call(post("/api/v1/manual-review/cases/" + id + "/disputes/resolve"), reviewer, Map.of("field", "payee", "resolution", "RESOLVED_BY_CONFIRMATION"), 200);
        // changing a confirmation makes the validation STALE: it is never treated as fresh
        call(put("/api/v1/cheques/" + chq + "/confirmations/PAYEE_NAME"), operator, Map.of("action", "CORRECT", "value", "Another Payee", "expectedVersion", confirmVersion(chq, "PAYEE_NAME")), 200);
        JsonNode stale = call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "REVIEWED_NO_CONCERN"), 409);
        assertThat(stale.get("message").asString()).contains("VALIDATION_STALE");
        call(post("/api/v1/cheques/" + chq + "/validation"), operator, null, 200); // fresh again
        JsonNode done = call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "REVIEWED_NO_CONCERN", "comment", "checked", "expectedVersion", call(get("/api/v1/manual-review/cases?status=IN_REVIEW"), reviewer, null, 200).get(0).get("version").asInt()), 200);
        assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(done.get("outcome").asString()).isEqualTo("REVIEWED_NO_CONCERN");
    }

    @Test
    void concernEscalationAndDisputedOutcomesNeedNoFreshEvidenceButStillAreRulesChecked() throws Exception {
        UUID id = open(cheque(true), operator);
        call(post("/api/v1/manual-review/cases/" + id + "/claim"), reviewer, null, 200);
        assertThat(code(call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "UNRESOLVED_DISPUTED"), 409))).isEqualTo("NO_OPEN_DISPUTE");
        assertThat(code(call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "PAID"), 400))).isEqualTo("REVIEW_OUTCOME_INVALID");
        assertThat(code(call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "ESCALATED", "expectedVersion", 99), 409))).isEqualTo("REVIEW_CONFLICT");
        call(post("/api/v1/manual-review/cases/" + id + "/disputes"), reviewer, Map.of("field", "amount_words", "reason", "ILLEGIBLE"), 200);
        assertThat(code(call(post("/api/v1/manual-review/cases/" + id + "/disputes"), reviewer, Map.of("field", "amount_words", "reason", "ILLEGIBLE"), 409))).isEqualTo("FIELD_ALREADY_DISPUTED");
        assertThat(code(call(post("/api/v1/manual-review/cases/" + id + "/disputes"), reviewer, Map.of("field", "signature", "reason", "ILLEGIBLE"), 400))).isEqualTo("REVIEW_FIELD_INVALID"); // signature is not a field
        assertThat(call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "UNRESOLVED_DISPUTED", "comment", "cannot read the words line"), 200).get("outcome").asString()).isEqualTo("UNRESOLVED_DISPUTED");
    }

    @Test
    void aCompletedCaseIsImmutableAndANewCaseGetsTheNextNumberWithFullHistory() throws Exception {
        UUID chq = cheque(true); UUID id = open(chq, operator);
        call(post("/api/v1/manual-review/cases/" + id + "/claim"), reviewer, null, 200);
        call(post("/api/v1/manual-review/cases/" + id + "/notes"), reviewer, Map.of("text", "private reviewer note"), 200);
        call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "ESCALATED"), 200);
        call(post("/api/v1/manual-review/cases/" + id + "/notes"), reviewer, Map.of("text", "late"), 409);
        call(post("/api/v1/manual-review/cases/" + id + "/release"), reviewer, null, 409);
        call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "CONCERN_RECORDED"), 409);
        UUID second = open(chq, reviewer);
        assertThat(call(get("/api/v1/manual-review/cases/" + second), reviewer, null, 200).get("summary").get("caseNumber").asInt()).isEqualTo(2);
        JsonNode first = call(get("/api/v1/manual-review/cases/" + id), reviewer, null, 200);
        assertThat(first.get("events").findValuesAsString("type")).containsExactly("OPENED", "CLAIMED", "NOTE", "COMPLETED");
        assertThat(first.get("summary").get("outcome").asString()).isEqualTo("ESCALATED");
    }

    @Test
    void everyActionIsAuditedWithoutValuesAndNothingOffersPaymentApprovalOrRejection() throws Exception {
        UUID chq = cheque(true); UUID id = open(chq, operator);
        call(post("/api/v1/manual-review/cases/" + id + "/claim"), reviewer, null, 200);
        call(post("/api/v1/manual-review/cases/" + id + "/notes"), reviewer, Map.of("text", "SECRETNOTE-123"), 200);
        call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "CONCERN_RECORDED", "comment", "SECRETCOMMENT-456"), 200);
        JsonNode d = call(get("/api/v1/manual-review/cases/" + id), reviewer, null, 200);
        List<AuditLog> a = audit.findAll().stream().filter(x -> x.getAction().startsWith("MANUAL_REVIEW")).toList();
        assertThat(a).extracting(AuditLog::getAction).contains("MANUAL_REVIEW_OPENED", "MANUAL_REVIEW_CLAIMED", "MANUAL_REVIEW_NOTE", "MANUAL_REVIEW_COMPLETED", "MANUAL_REVIEW_VIEWED");
        assertThat(a).allSatisfy(x -> assertThat(String.valueOf(x.getNewValue())).doesNotContain("SECRETNOTE").doesNotContain("SECRETCOMMENT").doesNotContain("Test Payee"));
        assertThat(a).allMatch(x -> x.getPerformedBy() != null); // every action is attributed to an authenticated user
        String all = d.toString().toLowerCase();
        assertThat(all).doesNotContain("\"payment").doesNotContain("\"approve").doesNotContain("\"reject");
        assertThat(d.get("notice").asString()).contains("does not approve, reject or pay anything");
        assertThat(d.get("sectionErrors")).isNotNull();
        assertThat(d.get("cheque").get("imageEndpoint").asString()).endsWith("/image");
    }

    @Test
    void suggestedListsOnlyChequesWithoutAnOpenCaseThatHaveAReason() throws Exception {
        UUID withOcr = cheque(true); cheque(false);
        JsonNode s = call(get("/api/v1/manual-review/suggested"), reviewer, null, 200);
        assertThat(s).hasSize(1);
        assertThat(s.get(0).get("chequeId").asString()).isEqualTo(withOcr.toString());
        assertThat(s.get(0).get("reasons").findValuesAsString("")).isNotNull();
        open(withOcr, operator);
        assertThat(call(get("/api/v1/manual-review/suggested"), reviewer, null, 200)).isEmpty();
    }

    // ---- Approve / Reject (reviewer decision) --------------------------------------------------------------------
    @Test
    void reviewerCanApproveAnEligibleCheque_andTheDecisionIsPersistedAndAudited() throws Exception {
        UUID chq = cheque(true); UUID id = open(chq, operator);
        call(post("/api/v1/manual-review/cases/" + id + "/claim"), reviewer, null, 200);
        makeEvidenceFresh(chq);
        JsonNode done = call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "APPROVED", "comment", "checked against the image"), 200);
        assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(done.get("outcome").asString()).isEqualTo("APPROVED");
        var row = cases.findById(id).orElseThrow();
        assertThat(row.getOutcome()).isEqualTo("APPROVED");
        assertThat(row.getCompletedAt()).isNotNull();
        assertThat(audit.findAll()).anyMatch(a -> "MANUAL_REVIEW_COMPLETED".equals(a.getAction()) && a.getPerformedBy() != null && String.valueOf(a.getNewValue()).contains("APPROVED"));
    }

    @Test
    void approvalDoesNotBypassTheM9Preconditions() throws Exception {
        UUID chq = cheque(true); UUID id = open(chq, operator);
        call(post("/api/v1/manual-review/cases/" + id + "/claim"), reviewer, null, 200);
        JsonNode r = call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "APPROVED"), 409); // no validation, no confirmations yet
        assertThat(code(r)).isEqualTo("REVIEW_PRECONDITIONS_NOT_MET");
        assertThat(r.get("message").asString()).startsWith("Approval cannot be recorded");
    }

    @Test
    void reviewerCanRejectOnlyWithAReason() throws Exception {
        UUID chq = cheque(true); UUID id = open(chq, operator);
        call(post("/api/v1/manual-review/cases/" + id + "/claim"), reviewer, null, 200);
        assertThat(code(call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "REJECTED"), 400))).isEqualTo("REJECTION_REASON_REQUIRED");
        assertThat(code(call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "REJECTED", "comment", "   "), 400))).isEqualTo("REJECTION_REASON_REQUIRED");
        JsonNode done = call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "REJECTED", "comment", "amount words do not match the figures"), 200);
        assertThat(done.get("outcome").asString()).isEqualTo("REJECTED");
        assertThat(cases.findById(id).orElseThrow().getOutcome()).isEqualTo("REJECTED");
    }

    @Test
    void operatorsAndAdministratorsCannotApproveOrReject_andAFinalDecisionCannotBeRepeated() throws Exception {
        UUID chq = cheque(true); UUID id = open(chq, operator);
        call(post("/api/v1/manual-review/cases/" + id + "/claim"), reviewer, null, 200);
        for (String outcome : List.of("APPROVED", "REJECTED")) {
            call(post("/api/v1/manual-review/cases/" + id + "/complete"), operator, Map.of("outcome", outcome, "comment", "x"), 403);
            call(post("/api/v1/manual-review/cases/" + id + "/complete"), admin, Map.of("outcome", outcome, "comment", "x"), 403);
        }
        assertThat(cases.findById(id).orElseThrow().getOutcome()).isNull(); // nothing was recorded by the refused calls
        call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "REJECTED", "comment", "first decision"), 200);
        call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "APPROVED"), 409); // final
        call(post("/api/v1/manual-review/cases/" + id + "/complete"), reviewer, Map.of("outcome", "REJECTED", "comment", "again"), 409);
        assertThat(cases.findById(id).orElseThrow().getOutcome()).isEqualTo("REJECTED");
    }
}
