package com.massmutual.cheque.decision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The SHIPPED configuration: the decision engine is disabled and every conservative policy default applies. */
@SpringBootTest
@AutoConfigureMockMvc
class DecisionDisabledIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques; @Autowired ChequeFieldConfirmationRepository confirmations;
    @Autowired ValidationRunRepository m5Runs; @Autowired ValidationResultRepository m5Results; @Autowired FraudRunRepository fraudRuns; @Autowired FraudModuleResultRepository fraudModules;
    @Autowired FraudFindingRepository fraudFindings; @Autowired DecisionRunRepository decisions; @Autowired AuditLogRepository audit; @Autowired OcrExtractionRepository extractions; @Autowired PasswordEncoder encoder;
    @Autowired DecisionProperties props;
    DecisionTestSupport t;

    @BeforeEach
    void setUp() { t = new DecisionTestSupport(mvc, mapper, users, cheques, confirmations, m5Runs, m5Results, fraudRuns, fraudModules, fraudFindings, decisions, audit, extractions, encoder); t.seedUsers(); }

    @AfterEach
    void tearDown() { t.clean(); }

    @Test
    void theBoundConfigurationIsDisabledAndConservative() {
        assertThat(props.enabled()).isFalse();
        assertThat(props.approvalPolicyConfirmed()).isFalse();
        assertThat(props.criticalRuleMapping()).isEmpty();
        assertThat(props.requiredFraudModules()).isEmpty();
    }

    @Test
    void whileDisabledComputeIsRefusedNothingIsStoredAndReadsReportNotRun() throws Exception {
        UUID id = t.cheque();
        String reviewer = t.token("reviewer");
        mvc.perform(post("/api/v1/cheques/" + id + "/decision").header("Authorization", reviewer)).andExpect(status().isConflict());
        JsonNode d = mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/decision").header("Authorization", reviewer)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(d.get("status").asString()).isEqualTo("NOT_RUN");
        assertThat(decisions.count()).isZero();
        assertThat(mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/decision-referral").header("Authorization", t.token("operator"))).andReturn().getResponse().getContentAsString()).get("status").asString()).isEqualTo("NOT_ANALYSED");
    }
}
