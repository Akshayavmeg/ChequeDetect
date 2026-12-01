package com.massmutual.cheque.fielddetect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.ocr.OcrClientException;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.storage.FileStorageService;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The field localisation workflow ENABLED, with a scripted detector (no model, no inference). Invented values only. */
@SpringBootTest(properties = {"app.ocr.yolo.enabled=true", "app.ocr.yolo.base-url=http://localhost:1", "app.ocr.yolo.api-key=test-key"})
@AutoConfigureMockMvc
@Import(FieldDetectIntegrationTest.Fake.class)
class FieldDetectIntegrationTest {
    static class FakeClient implements FieldDetectClient {
        volatile Function<byte[], String> behaviour;
        public String detect(byte[] f) { return behaviour.apply(f); }
    }

    @TestConfiguration
    static class Fake { @Bean @Primary FakeClient fakeFieldDetectClient() { return new FakeClient(); } }

    static final byte[] BYTES = "plain test bytes, not an image".getBytes(StandardCharsets.UTF_8);
    static final String SHA = sha(BYTES);

    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques; @Autowired AuditLogRepository audit;
    @Autowired PasswordEncoder encoder; @Autowired FileStorageService storage; @Autowired FieldAbsenceRepository absences; @Autowired FakeClient fake;
    String operator, reviewer, admin;

    @BeforeEach
    void setUp() throws Exception {
        clean();
        for (Role r : Role.values()) users.save(new User(r.name().toLowerCase() + ".demo", r.name().toLowerCase() + ".demo@massmutual.test", encoder.encode("Massmutual@123"), r));
        operator = token("operator"); reviewer = token("reviewer"); admin = token("admin");
        fake.behaviour = f -> response(SHA, List.of(det("date", 0.9), det("payee", 0.8), det("ifsc", 0.7)));
    }

    @AfterEach
    void clean() { absences.deleteAll(); cheques.deleteAll(); audit.deleteAll(); users.deleteAll(); }

    String token(String r) throws Exception { return "Bearer " + mapper.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"" + r + ".demo@massmutual.test\",\"password\":\"Massmutual@123\"}")).andReturn().getResponse().getContentAsString()).get("accessToken").asString(); }

    UUID cheque() { User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.demo", "operator.demo").orElseThrow(); return cheques.saveAndFlush(new Cheque(u, storage.store(BYTES, "bin"), "scan.png", "image/png", BYTES.length, SHA)).getId(); }

    static Map<String, Object> det(String cls, double score) { return Map.of("class", cls, "score", score, "bbox", List.of(10, 10, 100, 50), "source", "YOLOX_NANO_EXPERIMENTAL"); }

    String response(String sha, List<Map<String, Object>> dets) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("schema", "FIELD_DETECT_V1"); r.put("imageSha256", sha); r.put("imageSize", Map.of("width", 600, "height", 200)); r.put("model", Map.of("name", "exp-model", "sha256", "a".repeat(64)));
        r.put("detections", dets); r.put("processingMs", 5); r.put("note", "experimental");
        return mapper.writeValueAsString(r);
    }

    JsonNode call(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b, String tok, Object body, int expect) throws Exception {
        b = b.header("Authorization", tok);
        if (body != null) b = b.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        return mapper.readTree(mvc.perform(b).andExpect(status().is(expect)).andReturn().getResponse().getContentAsString());
    }

    String state(JsonNode run, String cls) { for (JsonNode s : run.get("states")) if (s.get("fieldClass").asString().equals(cls)) return s.get("state").asString(); return null; }

    @Test
    void aMissingFieldIsNotDetectedNeedsReviewNeverAbsent() throws Exception {
        UUID id = cheque();
        JsonNode r = call(post("/api/v1/cheques/" + id + "/field-detection"), operator, null, 200);
        assertThat(state(r, "date")).isEqualTo("DETECTED");
        assertThat(state(r, "amount_words")).isEqualTo("NOT_DETECTED_NEEDS_REVIEW");
        assertThat(r.toString()).doesNotContain("FIELD_ABSENT_CONFIRMED"); // the detector can never declare absence
        assertThat(r.get("notice").asString()).contains("not proof");
        assertThat(call(get("/api/v1/cheques/" + id + "/field-detection"), reviewer, null, 200).get("states")).hasSize(8);
    }

    @Test
    void onlyAnOperatorCanConfirmAbsenceOfAFieldTheDetectorDidNotFind() throws Exception {
        UUID id = cheque();
        call(post("/api/v1/cheques/" + id + "/field-detection/absence"), operator, Map.of("field", "amount_words", "note", "no words line on this layout"), 409); // needs a run first
        call(post("/api/v1/cheques/" + id + "/field-detection"), operator, null, 200);
        call(post("/api/v1/cheques/" + id + "/field-detection/absence"), reviewer, Map.of("field", "amount_words", "note", "no words line on this layout"), 403);
        call(post("/api/v1/cheques/" + id + "/field-detection/absence"), admin, Map.of("field", "amount_words", "note", "no words line on this layout"), 403); // role separation: an administrator does not process cheques
        assertThat(call(post("/api/v1/cheques/" + id + "/field-detection/absence"), operator, Map.of("field", "date", "note", "it is not there"), 409).get("errorCode").asString()).isEqualTo("FIELD_WAS_DETECTED");
        assertThat(call(post("/api/v1/cheques/" + id + "/field-detection/absence"), operator, Map.of("field", "amount_words", "note", "no"), 400).get("errorCode").asString()).isEqualTo("EVIDENCE_NOTE_REQUIRED");
        assertThat(call(post("/api/v1/cheques/" + id + "/field-detection/absence"), operator, Map.of("field", "signature", "note", "not applicable here"), 400).get("errorCode").asString()).isEqualTo("FIELD_INVALID");
        JsonNode r = call(post("/api/v1/cheques/" + id + "/field-detection/absence"), operator, Map.of("field", "amount_words", "note", "no words line on this layout"), 200);
        assertThat(state(r, "amount_words")).isEqualTo("FIELD_ABSENT_CONFIRMED");
        assertThat(state(r, "bank_name")).isEqualTo("NOT_DETECTED_NEEDS_REVIEW"); // everything else stays "needs review"
        assertThat(call(post("/api/v1/cheques/" + id + "/field-detection/absence"), operator, Map.of("field", "amount_words", "note", "again please"), 409).get("errorCode").asString()).isEqualTo("ABSENCE_ALREADY_CONFIRMED");
        List<AuditLog> a = audit.findAll().stream().filter(x -> x.getAction().equals("FIELD_ABSENCE_CONFIRMED")).toList();
        assertThat(a).hasSize(1);
        assertThat(a.get(0).getNewValue()).doesNotContain("no words line"); // the note is stored in its own row, not in the audit log
        assertThat(a.get(0).getPerformedBy()).isNotNull();
        JsonNode rv = call(post("/api/v1/cheques/" + id + "/field-detection/absence/amount_words/revoke"), operator, null, 200);
        assertThat(state(rv, "amount_words")).isEqualTo("NOT_DETECTED_NEEDS_REVIEW");
    }

    @Test
    void aLaterDetectionOfAConfirmedAbsentFieldIsShownAsAConflictNotHidden() throws Exception {
        UUID id = cheque();
        call(post("/api/v1/cheques/" + id + "/field-detection"), operator, null, 200);
        call(post("/api/v1/cheques/" + id + "/field-detection/absence"), operator, Map.of("field", "amount_words", "note", "no words line on this layout"), 200);
        fake.behaviour = f -> response(SHA, List.of(det("amount_words", 0.6)));
        JsonNode r = call(post("/api/v1/cheques/" + id + "/field-detection"), operator, null, 200);
        assertThat(state(r, "amount_words")).isEqualTo("DETECTED");
        assertThat(r.get("states").get(5).get("conflict").asBoolean()).isTrue();
    }

    @Test
    void badDetectorResponsesAreRejectedAndRecordedAsFailed() throws Exception {
        UUID id = cheque();
        fake.behaviour = f -> response("f".repeat(64), List.of(det("date", 0.9)));
        assertThat(call(post("/api/v1/cheques/" + id + "/field-detection"), operator, null, 502).get("errorCode").asString()).isEqualTo("FIELD_DETECT_FAILED");
        fake.behaviour = f -> response(SHA, List.of(det("signature", 0.9)));
        call(post("/api/v1/cheques/" + id + "/field-detection"), operator, null, 502); // a signature class is refused
        fake.behaviour = f -> response(SHA, List.of(Map.of("class", "date", "score", 1.5, "bbox", List.of(10, 10, 100, 50), "source", "x")));
        call(post("/api/v1/cheques/" + id + "/field-detection"), operator, null, 502);
        fake.behaviour = f -> response(SHA, List.of(Map.of("class", "date", "score", 0.9, "bbox", List.of(10, 10, 9000, 50), "source", "x")));
        call(post("/api/v1/cheques/" + id + "/field-detection"), operator, null, 502); // box outside the image
        fake.behaviour = f -> response(SHA, List.of(Map.of("class", "date", "score", 0.9, "bbox", List.of(10, 10, 100, 50), "source", "x", "text", "123")));
        call(post("/api/v1/cheques/" + id + "/field-detection"), operator, null, 502); // the detector may not return text
        fake.behaviour = f -> { throw new OcrClientException("FIELD_DETECT_UNAVAILABLE"); };
        call(post("/api/v1/cheques/" + id + "/field-detection"), operator, null, 502);
        assertThat(audit.findAll().stream().filter(x -> x.getAction().equals("FIELD_DETECTION_FAILED")).count()).isEqualTo(6);
        assertThat(call(get("/api/v1/cheques/" + id + "/field-detection"), reviewer, null, 200).get("status").asString()).isEqualTo("FAILED");
    }

    @Test
    void reviewersCanReadButNotRun() throws Exception {
        UUID id = cheque();
        call(post("/api/v1/cheques/" + id + "/field-detection"), reviewer, null, 403);
        assertThat(call(get("/api/v1/cheques/" + id + "/field-detection"), reviewer, null, 200).get("status").asString()).isEqualTo("NOT_RUN");
    }

    static String sha(byte[] d) { try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(d)); } catch (Exception e) { throw new IllegalStateException(e); } }
}
