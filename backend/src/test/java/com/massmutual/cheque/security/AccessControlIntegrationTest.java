package com.massmutual.cheque.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.UserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

/**
 * Role separation, enforced on the server whatever the UI shows: ADMIN administers and monitors (never uploads, reads, confirms or works a case), OPERATOR processes cheques,
 * REVIEWER works review cases. Every row is called directly with each role's own token: a disallowed role must get exactly 403, an allowed role anything but 401/403
 * (the handler may then answer 404/409/400 for the fixture data; only authorisation is under test here).
 */
@SpringBootTest
@AutoConfigureMockMvc
class AccessControlIntegrationTest {
    enum R { ADMIN, OPERATOR, REVIEWER }
    record Ep(HttpMethod method, String path, String json, boolean multipart, R... allowed) {}

    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques; @Autowired AuditLogRepository audit; @Autowired PasswordEncoder encoder;
    Map<R, String> tokens = new java.util.EnumMap<>(R.class);
    UUID cheque, caseId = UUID.randomUUID();

    @BeforeEach
    void setUp() throws Exception {
        clean();
        for (R r : R.values()) {
            String name = r.name().toLowerCase() + ".rbac";
            users.save(new User(name, name + "@x.test", encoder.encode("Pw@12345"), Role.valueOf(r.name())));
            tokens.put(r, "Bearer " + mapper.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"" + name + "@x.test\",\"password\":\"Pw@12345\"}")).andReturn().getResponse().getContentAsString()).get("accessToken").asString());
        }
        cheque = cheques.saveAndFlush(new Cheque(users.findAll().get(0), "t/" + UUID.randomUUID(), "rbac.png", "image/png", 1, "d".repeat(64))).getId();
    }

    @AfterEach
    void clean() { cheques.deleteAll(); audit.deleteAll(); users.deleteAll(); }

    List<Ep> matrix() {
        String c = "/api/v1/cheques/" + cheque, mr = "/api/v1/manual-review";
        R[] all = R.values(); R[] ar = {R.ADMIN, R.REVIEWER}, or = {R.OPERATOR, R.REVIEWER}, op = {R.OPERATOR}, adm = {R.ADMIN}, rev = {R.REVIEWER};
        List<Ep> l = new ArrayList<>();
        // operator-only processing
        l.add(new Ep(HttpMethod.POST, "/api/v1/cheques", null, true, op));
        l.add(new Ep(HttpMethod.POST, c + "/ocr", null, false, op));
        l.add(new Ep(HttpMethod.PUT, c + "/confirmations/ACCOUNT_NUMBER", "{\"action\":\"MARK_UNREADABLE\",\"expectedVersion\":0}", false, op));
        l.add(new Ep(HttpMethod.POST, c + "/validation", null, false, op));
        l.add(new Ep(HttpMethod.POST, c + "/dual-ocr", null, false, op));
        l.add(new Ep(HttpMethod.POST, c + "/dual-ocr/selections", "{\"field\":\"payeeName\",\"source\":\"BASELINE\",\"runId\":\"" + UUID.randomUUID() + "\",\"expectedVersion\":0}", false, op));
        l.add(new Ep(HttpMethod.POST, c + "/ocr-enhancement", null, false, op));
        l.add(new Ep(HttpMethod.POST, c + "/ocr-enhancement/payee-selection", "{\"runId\":\"" + UUID.randomUUID() + "\",\"rank\":1,\"expectedVersion\":0}", false, op));
        l.add(new Ep(HttpMethod.POST, c + "/field-detection", null, false, op));
        l.add(new Ep(HttpMethod.POST, c + "/field-detection/absence", "{\"field\":\"payee\",\"note\":\"n\"}", false, op));
        l.add(new Ep(HttpMethod.POST, c + "/field-detection/absence/payee/revoke", null, false, op));
        // fraud/anomaly findings: everyone views; operator and reviewer run
        l.add(new Ep(HttpMethod.GET, c + "/fraud-analysis", null, false, all));
        l.add(new Ep(HttpMethod.GET, c + "/fraud-analysis/history", null, false, all));
        l.add(new Ep(HttpMethod.POST, c + "/fraud-analysis", null, false, or));
        // risk recommendation: reviewer computes, administrator may view
        l.add(new Ep(HttpMethod.POST, c + "/decision", null, false, rev));
        l.add(new Ep(HttpMethod.GET, c + "/decision", null, false, ar));
        l.add(new Ep(HttpMethod.GET, c + "/decision/history", null, false, ar));
        // review: admin monitors and assigns; reviewer works; operator/reviewer refer
        l.add(new Ep(HttpMethod.GET, mr + "/cases", null, false, ar));
        l.add(new Ep(HttpMethod.GET, mr + "/suggested", null, false, ar));
        l.add(new Ep(HttpMethod.GET, mr + "/cases/" + caseId, null, false, ar));
        l.add(new Ep(HttpMethod.POST, mr + "/cheques/" + cheque + "/case", "{\"reason\":\"OPERATOR_REFERRAL\"}", false, or));
        l.add(new Ep(HttpMethod.POST, mr + "/cases/" + caseId + "/assign", "{\"assignee\":\"reviewer.rbac\"}", false, adm));
        l.add(new Ep(HttpMethod.POST, mr + "/cases/" + caseId + "/claim", null, false, rev));
        l.add(new Ep(HttpMethod.POST, mr + "/cases/" + caseId + "/release", null, false, rev));
        l.add(new Ep(HttpMethod.POST, mr + "/cases/" + caseId + "/notes", "{\"text\":\"n\"}", false, rev));
        l.add(new Ep(HttpMethod.POST, mr + "/cases/" + caseId + "/disputes", "{\"field\":\"payee\",\"reason\":\"ILLEGIBLE\"}", false, rev));
        l.add(new Ep(HttpMethod.POST, mr + "/cases/" + caseId + "/disputes/resolve", "{\"field\":\"payee\",\"resolution\":\"RESOLVED_BY_CONFIRMATION\"}", false, rev));
        l.add(new Ep(HttpMethod.POST, mr + "/cases/" + caseId + "/complete", "{\"outcome\":\"CONCERN_RECORDED\",\"comment\":\"c\",\"expectedVersion\":0}", false, rev));
        // administration
        l.add(new Ep(HttpMethod.GET, "/api/v1/audit-logs", null, false, adm));
        l.add(new Ep(HttpMethod.GET, "/api/v1/admin/users", null, false, adm));
        l.add(new Ep(HttpMethod.GET, "/api/v1/admin/settings", null, false, adm));
        // shared reads
        l.add(new Ep(HttpMethod.GET, "/api/v1/cheques", null, false, all));
        l.add(new Ep(HttpMethod.GET, c, null, false, all));
        l.add(new Ep(HttpMethod.GET, c + "/ocr", null, false, all));
        l.add(new Ep(HttpMethod.GET, c + "/progress", null, false, all));
        l.add(new Ep(HttpMethod.GET, "/api/v1/stats/overview", null, false, all));
        l.add(new Ep(HttpMethod.GET, "/api/v1/cheques/search?q=rbac", null, false, all));
        return l;
    }

    RequestBuilder build(Ep e, String auth) {
        if (e.multipart()) {
            var m = multipart(e.path()).file(new MockMultipartFile("file", "x.png", "image/png", new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0}));
            return auth == null ? m : m.header("Authorization", auth);
        }
        MockHttpServletRequestBuilder b = request(e.method(), e.path());
        if (e.json() != null) b = b.contentType(MediaType.APPLICATION_JSON).content(e.json());
        return auth == null ? b : b.header("Authorization", auth);
    }

    @Test
    void everyEndpointAllowsExactlyItsRolesAndRefusesTheRestWith403() throws Exception {
        List<String> wrong = new ArrayList<>();
        for (Ep e : matrix()) {
            for (R r : R.values()) {
                int s = mvc.perform(build(e, tokens.get(r))).andReturn().getResponse().getStatus();
                boolean allowed = List.of(e.allowed()).contains(r);
                if (allowed && (s == 401 || s == 403)) wrong.add(r + " should be ALLOWED " + e.method() + " " + e.path() + " but got " + s);
                if (!allowed && s != 403) wrong.add(r + " should get 403 on " + e.method() + " " + e.path() + " but got " + s);
            }
        }
        assertThat(wrong).as("RBAC violations").isEmpty();
    }

    @Test
    void noTokenIsRefusedWith401EverywhereExceptLogin() throws Exception {
        List<String> wrong = new ArrayList<>();
        for (Ep e : matrix()) {
            int s = mvc.perform(build(e, null)).andReturn().getResponse().getStatus();
            if (s != 401) wrong.add(e.method() + " " + e.path() + " -> " + s);
        }
        assertThat(wrong).isEmpty();
    }

    @Test
    void anAdministratorCannotUploadEvenWithAValidFile() throws Exception {
        int s = mvc.perform(multipart("/api/v1/cheques").file(new MockMultipartFile("file", "x.png", "image/png", new byte[] {(byte) 0x89, 'P', 'N', 'G'})).header("Authorization", tokens.get(R.ADMIN))).andReturn().getResponse().getStatus();
        assertThat(s).isEqualTo(403);
        assertThat(cheques.count()).isEqualTo(1); // only the fixture cheque: nothing was stored
    }
}
