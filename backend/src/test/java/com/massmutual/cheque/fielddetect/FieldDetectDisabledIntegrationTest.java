package com.massmutual.cheque.fielddetect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.UserRepository;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** The SHIPPED configuration: field detection is disabled; nothing runs, nothing is stored. */
@SpringBootTest
@AutoConfigureMockMvc
class FieldDetectDisabledIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques; @Autowired AuditLogRepository audit; @Autowired PasswordEncoder encoder;
    @Autowired FieldDetectProperties props; @Autowired FieldAbsenceRepository absences;

    @AfterEach
    void clean() { absences.deleteAll(); cheques.deleteAll(); audit.deleteAll(); users.deleteAll(); }

    @Test
    void shipsOffAndRefusesEverythingWhileOff() throws Exception {
        assertThat(props.enabled()).isFalse();
        users.save(new User("operator.demo", "operator.demo@massmutual.test", encoder.encode("Massmutual@123"), Role.OPERATOR));
        String tok = "Bearer " + mapper.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"operator.demo@massmutual.test\",\"password\":\"Massmutual@123\"}")).andReturn().getResponse().getContentAsString()).get("accessToken").asString();
        UUID id = cheques.saveAndFlush(new Cheque(users.findAll().get(0), "x/y.png", "s.png", "image/png", 1, "a".repeat(64))).getId();
        assertThat(mapper.readTree(mvc.perform(get("/api/v1/field-detection/status").header("Authorization", tok)).andReturn().getResponse().getContentAsString()).get("enabled").asBoolean()).isFalse();
        assertThat(mapper.readTree(mvc.perform(post("/api/v1/cheques/" + id + "/field-detection").header("Authorization", tok)).andExpect(status().isConflict()).andReturn().getResponse().getContentAsString()).get("errorCode").asString()).isEqualTo("FIELD_DETECT_DISABLED");
        assertThat(mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/field-detection").header("Authorization", tok)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("status").asString()).isEqualTo("DISABLED");
        mvc.perform(post("/api/v1/cheques/" + id + "/field-detection/absence").header("Authorization", tok).contentType(MediaType.APPLICATION_JSON).content("{\"field\":\"date\",\"note\":\"anything here\"}")).andExpect(status().isConflict());
        assertThat(absences.count()).isZero();
    }
}
