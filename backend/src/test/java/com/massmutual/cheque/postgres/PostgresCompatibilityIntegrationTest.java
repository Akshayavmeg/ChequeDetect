package com.massmutual.cheque.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.fraud.FraudAnalysisRun;
import com.massmutual.cheque.fraud.FraudRunRepository;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.UserRepository;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs the new read-only admin/search/statistics queries on a REAL PostgreSQL (a throw-away embedded server in a temp directory on a random local port, never the live
 * database), on the schema built by the project's own Flyway migrations (database/migrations), with Hibernate in validate mode. H2 is lenient about SQL that PostgreSQL rejects,
 * so the H2 suite cannot prove these queries.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PostgresCompatibilityIntegrationTest {
    static EmbeddedPostgres pg;

    @BeforeAll
    static void start() throws IOException { pg = EmbeddedPostgres.builder().start(); }

    @AfterAll
    static void stop() throws IOException { if (pg != null) pg.close(); }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws IOException {
        if (pg == null) pg = EmbeddedPostgres.builder().start();
        r.add("spring.datasource.url", () -> pg.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "");
        r.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        r.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        r.add("spring.flyway.enabled", () -> "true");
        r.add("spring.flyway.locations", () -> "filesystem:../database/migrations");
        r.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
    }

    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques;
    @Autowired ChequeFieldConfirmationRepository confirmations; @Autowired AuditLogRepository audit; @Autowired PasswordEncoder encoder; @Autowired FraudRunRepository fraudRuns;

    /** The database is shared by the tests in this class, so each starts empty (children before parents because of the foreign keys). */
    @BeforeEach @AfterEach
    void clean() { fraudRuns.deleteAll(); confirmations.deleteAll(); audit.deleteAll(); cheques.deleteAll(); users.deleteAll(); }

    String login(String name, Role role) throws Exception {
        users.save(new User(name, name + "@x.test", encoder.encode("Pw@12345"), role));
        return "Bearer " + mapper.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"" + name + "@x.test\",\"password\":\"Pw@12345\"}")).andReturn().getResponse().getContentAsString()).get("accessToken").asString();
    }

    JsonNode json(String url, String token) throws Exception { return mapper.readTree(mvc.perform(get(url).header("Authorization", token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()); }

    @Test
    void searchStatsAuditUsersAndSettingsRunOnRealPostgres() throws Exception {
        String admin = login("admin.pg", Role.ADMIN), operator = login("operator.pg", Role.OPERATOR);
        User u = users.findByUsernameIgnoreCaseOrEmailIgnoreCase("operator.pg", "operator.pg").orElseThrow(); // the uploader the test searches for
        Cheque c = cheques.saveAndFlush(new Cheque(u, "t/" + UUID.randomUUID(), "salary_slip.png", "image/png", 1, "a".repeat(64)));
        confirmations.saveAndFlush(new ChequeFieldConfirmation(c.getId(), "PAYEE_NAME", 1, null, null, null, null, null, "CORRECTED", "Anand Constructions", u.getId()));
        confirmations.saveAndFlush(new ChequeFieldConfirmation(c.getId(), "ACCOUNT_NUMBER", 1, null, null, null, null, null, "CORRECTED", "123456789012", u.getId()));
        audit.saveAndFlush(new AuditLog("CHEQUE", c.getId(), "CHEQUE_UPLOADED", u.getId(), "{\"a\":1}", "1.2.3.4"));

        // UUID-to-string search (the query that could not be proven on H2): by reference prefix, by file name, by uploader
        assertThat(json("/api/v1/cheques/search?q=" + c.getId().toString().substring(0, 8), admin)).hasSize(1);
        assertThat(json("/api/v1/cheques/search?q=" + c.getId().toString().substring(9, 18), operator)).hasSize(1); // a middle slice: proves cast(uuid as text) really renders the dashed form
        assertThat(json("/api/v1/cheques/search?q=SALARY", operator)).hasSize(1); // case-insensitive
        assertThat(json("/api/v1/cheques/search?q=salary_slip", operator)).hasSize(1); // underscore is literal (ESCAPE clause valid on PostgreSQL)
        assertThat(json("/api/v1/cheques/search?q=salary_slap", operator)).isEmpty();
        assertThat(json("/api/v1/cheques/search?q=sal%25", operator)).isEmpty();
        assertThat(json("/api/v1/cheques/search?q=operator.pg", admin)).hasSize(1);
        // financial search: confirmed payee and account suffix for ADMIN, nothing for OPERATOR
        assertThat(json("/api/v1/cheques/search?q=anand", admin)).hasSize(1);
        assertThat(json("/api/v1/cheques/search?q=9012", admin)).hasSize(1);
        assertThat(json("/api/v1/cheques/search?q=anand", operator)).isEmpty();
        assertThat(json("/api/v1/cheques/search?q=9012", operator)).isEmpty();
        assertThat(json("/api/v1/cheques/search?q=nomatchatall", admin)).isEmpty();

        JsonNode o = json("/api/v1/stats/overview?days=7", operator);
        assertThat(o.get("totalCheques").asInt()).isEqualTo(1);
        assertThat(o.get("byStatus").get("UPLOADED").asInt()).isEqualTo(1);
        assertThat(o.get("uploadsPerDay")).hasSize(7);
        assertThat(o.get("reviewCasesByStatus")).isEmpty();
        assertThat(o.get("fraudChequesByPriority")).isEmpty(); // latest-run-per-cheque subqueries are valid PostgreSQL
        assertThat(o.get("decisionChequesByRecommendation")).isEmpty();
        assertThat(o.get("fraudRunsTotal").asInt()).isZero();

        JsonNode a = json("/api/v1/audit-logs?action=CHEQUE_UPLOADED&entityType=CHEQUE", admin);
        assertThat(a.get("totalElements").asInt()).isEqualTo(1);
        assertThat(a.get("actions").toString()).contains("CHEQUE_UPLOADED");
        assertThat(json("/api/v1/audit-logs?action=NOPE", admin).get("totalElements").asInt()).isZero();
        assertThat(json("/api/v1/admin/users", admin)).hasSize(2);
        assertThat(json("/api/v1/admin/settings", admin).toString()).contains("app.fraud.modules.ANOMALY");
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
