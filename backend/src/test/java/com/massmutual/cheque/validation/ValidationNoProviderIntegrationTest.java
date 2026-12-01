package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** No banking provider configured (the production-like default): banking rules are INCONCLUSIVE, never FAIL; the others still work. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestClockConfig.class)
class ValidationNoProviderIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired ChequeRepository cheques;
    @Autowired OcrExtractionRepository extractions;
    @Autowired ChequeFieldConfirmationRepository confirmations;
    @Autowired ValidationRunRepository runs;
    @Autowired ValidationResultRepository results;
    @Autowired AuditLogRepository audit;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager tx;
    @Autowired(required = false) com.massmutual.cheque.validation.banking.BankingDataProvider provider;

    ValidationTestSupport t;

    @BeforeEach
    void setUp() {
        t = new ValidationTestSupport(mvc, mapper, users, cheques, extractions, confirmations, runs, results, audit, encoder, tx);
        t.seedUsers();
    }

    @AfterEach
    void tearDown() { t.clean(); }

    @Test
    void noMockBeanExistsWithoutTheDevOrTestProfile() {
        assertThat(provider).isNull();
    }

    @Test
    void bankingRulesAreInconclusiveButTheOthersStillWork() throws Exception {
        UUID id = t.cheque(ValidationTestSupport.sha('a'), t.goodPayload(), true);
        for (String[] f : new String[][] {{"ACCOUNT_NUMBER", "CONFIRM_AS_READ"}, {"CHEQUE_DATE", "CORRECT"}}) {
            String body = f[1].equals("CORRECT") ? "{\"action\":\"CORRECT\",\"value\":\"2026-01-05\",\"expectedVersion\":0}" : "{\"action\":\"CONFIRM_AS_READ\",\"expectedVersion\":0}";
            mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/" + f[0]).header("Authorization", t.token("operator")).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk());
        }
        String json = mvc.perform(post("/api/v1/cheques/" + id + "/validation").header("Authorization", t.token("operator"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode run = mapper.readTree(json);
        assertThat(run.get("bankingSource").asString()).isEqualTo("NONE");
        java.util.Map<String, String> outcome = new java.util.HashMap<>();
        java.util.Map<String, String> codes = new java.util.HashMap<>();
        for (JsonNode r : run.get("results")) {
            outcome.put(r.get("rule").asString(), r.get("outcome").asString());
            codes.put(r.get("rule").asString(), r.get("codes").toString());
        }
        assertThat(outcome.get("ACCOUNT_STATUS")).isEqualTo("INCONCLUSIVE");
        assertThat(codes.get("ACCOUNT_STATUS")).contains("BANKING_DATA_UNAVAILABLE");
        assertThat(outcome.get("CHEQUE_SERIES")).isEqualTo("INCONCLUSIVE");
        assertThat(outcome.get("IFSC_BANK")).isEqualTo("INCONCLUSIVE");
        assertThat(outcome.get("CHEQUE_DATE")).isEqualTo("FAIL"); // needs no banking data
        assertThat(outcome.values()).doesNotContain("ERROR");
    }
}
