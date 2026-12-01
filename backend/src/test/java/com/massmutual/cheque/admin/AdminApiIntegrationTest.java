package com.massmutual.cheque.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.fraud.FraudAnalysisRun;
import com.massmutual.cheque.fraud.FraudRunRepository;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.UserRepository;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Aggregates come from the database over all cheques; audit, users and settings are ADMIN only and never expose secrets or hashes. Runs on the in-memory test database only. */
@SpringBootTest
@AutoConfigureMockMvc
class AdminApiIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques; @Autowired AuditLogRepository audit; @Autowired PasswordEncoder encoder; @Autowired FraudRunRepository fraudRuns;
    String admin, operator;

    String login(String name, Role role) throws Exception {
        users.save(new User(name, name + "@x.test", encoder.encode("Pw@12345"), role));
        return "Bearer " + mapper.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"" + name + "@x.test\",\"password\":\"Pw@12345\"}")).andReturn().getResponse().getContentAsString()).get("accessToken").asString();
    }

    @BeforeEach
    void setUp() throws Exception { clean(); admin = login("admin.t", Role.ADMIN); operator = login("operator.t", Role.OPERATOR); }

    @AfterEach
    void clean() { fraudRuns.deleteAll(); cheques.deleteAll(); audit.deleteAll(); users.deleteAll(); }

    JsonNode json(String url, String token) throws Exception { return mapper.readTree(mvc.perform(get(url).header("Authorization", token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()); }

    @Test
    void overviewCountsEveryChequeNotAPage() throws Exception {
        User u = users.findAll().get(0);
        for (int i = 0; i < 130; i++) cheques.save(new Cheque(u, "t/" + UUID.randomUUID(), "f" + i + ".png", "image/png", 1, UUID.randomUUID().toString().replace("-", "").repeat(2)));
        JsonNode o = json("/api/v1/stats/overview?days=7", operator);
        assertThat(o.get("totalCheques").asInt()).isEqualTo(130); // more than the 100-row page cap
        assertThat(o.get("byStatus").get("UPLOADED").asInt()).isEqualTo(130);
        assertThat(o.get("uploadsPerDay")).hasSize(7);
        assertThat(o.get("avgOcrSeconds").isNull()).isTrue(); // no finished read: unavailable, not zero
        assertThat(o.get("timeZone").asString()).isNotBlank();
        assertThat(o.get("fraudChequesByPriority")).isEmpty();
        assertThat(o.get("modulesEnabled").get("ANOMALY").asBoolean()).isFalse();
    }

    @Test
    void auditUsersAndSettingsAreAdminOnlyAndSafe() throws Exception {
        for (String url : new String[] {"/api/v1/audit-logs", "/api/v1/admin/users", "/api/v1/admin/settings"})
            mvc.perform(get(url).header("Authorization", operator)).andExpect(status().isForbidden());
        audit.save(new AuditLog("CHEQUE", UUID.randomUUID(), "CHEQUE_UPLOADED", users.findAll().get(0).getId(), "{\"secret\":\"x\"}", "1.2.3.4"));
        JsonNode a = json("/api/v1/audit-logs?action=CHEQUE_UPLOADED", admin);
        assertThat(a.get("totalElements").asInt()).isEqualTo(1);
        assertThat(a.get("content").get(0).has("newValue")).isFalse();
        assertThat(a.get("content").get(0).get("actor").asString()).isNotBlank();
        assertThat(json("/api/v1/audit-logs?action=NOPE", admin).get("totalElements").asInt()).isZero();
        String us = json("/api/v1/admin/users", admin).toString();
        assertThat(us).contains("admin.t").doesNotContain("passwordHash").doesNotContain("$2a$");
        String st = json("/api/v1/admin/settings", admin).toString();
        assertThat(st).contains("app.fraud.modules.ANOMALY").doesNotContain("secret").doesNotContain("api-key").doesNotContain("password");
    }

    @Test
    void searchFindsByFileAndRespectsRole() throws Exception {
        User u = users.findAll().get(0);
        Cheque c = cheques.save(new Cheque(u, "t/" + UUID.randomUUID(), "salary_slip.png", "image/png", 1, "a".repeat(64)));
        assertThat(json("/api/v1/cheques/search?q=salary", operator)).hasSize(1);
        assertThat(json("/api/v1/cheques/search?q=" + c.getId().toString().substring(0, 8), admin)).hasSize(1);
        assertThat(json("/api/v1/cheques/search?q=salary_slip", operator)).hasSize(1); // an underscore in the query is literal, not a wildcard
        assertThat(json("/api/v1/cheques/search?q=salary_slap", operator)).isEmpty();
        assertThat(json("/api/v1/cheques/search?q=sal%25", operator)).isEmpty(); // a typed percent sign is literal too
        assertThat(json("/api/v1/cheques/search?q=zzzz", admin)).isEmpty();
        assertThat(json("/api/v1/cheques/search?q=s", admin)).isEmpty(); // too short to search
    }

    @Test
    void fraudCountsAreOneLatestCompletedRunPerCheque() throws Exception {
        String admin = login("admin.fr", Role.ADMIN);
        User u = users.findAll().get(0);
        Cheque a = cheques.saveAndFlush(new Cheque(u, "t/" + UUID.randomUUID(), "a.png", "image/png", 1, "b".repeat(64)));
        Cheque b = cheques.saveAndFlush(new Cheque(u, "t/" + UUID.randomUUID(), "b.png", "image/png", 1, "c".repeat(64)));
        FraudAnalysisRun a1 = new FraudAnalysisRun(a.getId(), 1, u.getId(), "r", "h"); a1.complete("HIGH", "[]", "[]", "{}", null, null);
        FraudAnalysisRun a2 = new FraudAnalysisRun(a.getId(), 2, u.getId(), "r", "h"); a2.complete("ELEVATED", "[]", "[]", "{}", null, null); // supersedes run 1
        FraudAnalysisRun b1 = new FraudAnalysisRun(b.getId(), 1, u.getId(), "r", "h"); b1.fail("AI_SERVICE_TIMEOUT"); // failed: never counted
        fraudRuns.saveAllAndFlush(java.util.List.of(a1, a2, b1));
        JsonNode o = json("/api/v1/stats/overview", admin);
        assertThat(o.get("fraudChequesByPriority").get("ELEVATED").asInt()).isEqualTo(1);
        assertThat(o.get("fraudChequesByPriority").has("HIGH")).isFalse(); // the superseded run does not make the cheque count twice
        assertThat(o.get("fraudRunsTotal").asInt()).isEqualTo(2); // both completed runs exist as history; the failed one is excluded
    }
}
