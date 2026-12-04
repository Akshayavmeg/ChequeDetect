package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * All eight OCR-extracted fields are operator-correctable through the real API and database (V14 widened the CHECK constraint that
 * used to refuse four of them). Invented generic values only. The original OCR reading is never altered; a correction of one field
 * never touches another; failures name the problem; roles behave as before.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestClockConfig.class)
class EightFieldCorrectionIntegrationTest {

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

    ValidationTestSupport t;

    @BeforeEach
    void setUp() {
        t = new ValidationTestSupport(mvc, mapper, users, cheques, extractions, confirmations, runs, results, audit, encoder, tx);
        t.seedUsers();
    }

    @AfterEach
    void tearDown() { t.clean(); }

    /** goodPayload with the two amount fields read too, so all eight are DETECTED. */
    private UUID chequeWithAllEight() throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(t.goodPayload());
        for (var e : Map.of("amountNumeric", "1500.50", "amountWords", "One thousand five hundred and fifty paise only").entrySet()) {
            ObjectNode f = (ObjectNode) root.get("fields").get(e.getKey());
            f.put("value", e.getValue()).put("confidence", 0.8).put("status", "DETECTED");
        }
        return t.cheque(ValidationTestSupport.sha('e'), mapper.writeValueAsString(root), true);
    }

    private ResultActions send(UUID id, String field, String action, String value, int version, String role) throws Exception {
        ObjectNode b = mapper.createObjectNode().put("action", action).put("expectedVersion", version);
        if (value != null) b.put("value", value);
        return mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/" + field).header("Authorization", t.token(role))
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(b)));
    }

    private JsonNode confirmations(UUID id, String role) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/v1/cheques/" + id + "/confirmations").header("Authorization", t.token(role)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static JsonNode find(JsonNode r, String field) {
        for (JsonNode f : r.get("fields")) if (f.get("field").asString().equals(field)) return f;
        throw new AssertionError("missing " + field);
    }

    // OCR key, API field, original OCR value, operator correction (stored form)
    static final Map<String, String[]> CORRECTIONS = new LinkedHashMap<>();
    static {
        CORRECTIONS.put("ACCOUNT_NUMBER", new String[] {"999900000001", "000123456789012"});   // leading zeros survive
        CORRECTIONS.put("AMOUNT", new String[] {"1500.50", "2500.5"});                         // stored as 2500.50
        CORRECTIONS.put("AMOUNT_WORDS", new String[] {"One thousand five hundred and fifty paise only", "Two thousand five hundred rupees only"});
        CORRECTIONS.put("BANK_NAME", new String[] {"AXIS BANK", "ICICI BANK"});
        CORRECTIONS.put("CHEQUE_DATE", new String[] {"2026-11-20", "2026-11-21"});
        CORRECTIONS.put("CHEQUE_NUMBER", new String[] {"100001", "000045"});                   // leading zeros survive
        CORRECTIONS.put("IFSC", new String[] {"UTIB0MOCK01", "icic0001234"});                  // upper-cased to ICIC0001234
        CORRECTIONS.put("PAYEE_NAME", new String[] {"Test Payee Alpha", "Test Payee Beta"});
    }

    @Test
    void listsAllEightExtractedFieldsPlusTheSeparateExpectedPayee() throws Exception {
        UUID id = chequeWithAllEight();
        JsonNode r = confirmations(id, "operator");
        assertThat(r.get("fields")).hasSize(10);
        for (var e : CORRECTIONS.entrySet()) {
            assertThat(find(r, e.getKey()).get("ocr").get("value").asString()).isEqualTo(e.getValue()[0]);
        }
        assertThat(find(r, "EXPECTED_PAYEE").get("ocr").isNull()).isTrue();
    }

    @Test
    void everyFieldSavesIndependentlyAndTheOriginalOcrReadingIsNeverAltered() throws Exception {
        UUID id = chequeWithAllEight();
        Map<String, String> expected = Map.of("AMOUNT", "2500.50", "IFSC", "ICIC0001234");
        for (var e : CORRECTIONS.entrySet()) {
            send(id, e.getKey(), "CORRECT", e.getValue()[1], 0, "operator").andExpect(status().isOk())
                    .andExpect(jsonPath("$.current.status").value("CORRECTED"))
                    .andExpect(jsonPath("$.current.value").value(expected.getOrDefault(e.getKey(), e.getValue()[1])))
                    .andExpect(jsonPath("$.ocr.value").value(e.getValue()[0]));
        }
        JsonNode r = confirmations(id, "reviewer"); // a fresh read = what a page refresh shows; reviewers may read
        for (var e : CORRECTIONS.entrySet()) {
            JsonNode f = find(r, e.getKey());
            assertThat(f.get("current").get("value").asString()).isEqualTo(expected.getOrDefault(e.getKey(), e.getValue()[1]));
            assertThat(f.get("current").get("version").asInt()).isEqualTo(1);       // saving one field never bumped another
            assertThat(f.get("ocr").get("value").asString()).isEqualTo(e.getValue()[0]); // original OCR unchanged
            var rows = confirmations.findByChequeIdAndFieldOrderByVersionDesc(id, e.getKey());
            assertThat(rows).hasSize(1);
            assertThat(rows.get(0).getOcrValue()).isEqualTo(e.getValue()[0]);        // snapshot kept beside the correction
            assertThat(rows.get(0).getConfirmedBy()).isNotNull();
            assertThat(rows.get(0).getConfirmedAt()).isNotNull();
        }
        assertThat(audit.findAll().stream().filter(a -> "FIELD_CORRECTED".equals(a.getAction())).count()).isEqualTo(8);
    }

    @Test
    void aSecondCorrectionAddsAVersionAndKeepsHistory() throws Exception {
        UUID id = chequeWithAllEight();
        send(id, "IFSC", "CORRECT", "ICIC0001234", 0, "operator").andExpect(status().isOk());
        send(id, "IFSC", "CORRECT", "SBIN0001234", 1, "operator").andExpect(status().isOk()).andExpect(jsonPath("$.current.version").value(2));
        assertThat(confirmations.findByChequeIdAndFieldOrderByVersionDesc(id, "IFSC")).hasSize(2);
        assertThat(find(confirmations(id, "operator"), "BANK_NAME").get("current").isNull()).isTrue(); // neighbours untouched
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "ACCOUNT_NUMBER|12ab|Account number must be 9 to 18 digits",
            "AMOUNT|1,500|Amount must be a plain number",
            "AMOUNT|0|Amount must be more than zero",
            "AMOUNT_WORDS|Rs 1500|Amount in words must be",
            "BANK_NAME|!|Bank name must be",
            "CHEQUE_DATE|20-11-2026|Cheque date must be a real date written yyyy-mm-dd",
            "CHEQUE_NUMBER|12345|Cheque number must be exactly 6 digits",
            "IFSC|UTIB1001234|IFSC must be 11 characters",
            "PAYEE_NAME|X|Payee name must be 2 to 100 characters"})
    void invalidValuesGetASpecificMessageThatNeverEchoesTheValue(String field, String bad, String message) throws Exception {
        UUID id = chequeWithAllEight();
        send(id, field, "CORRECT", bad, 0, "operator").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("CONFIRMATION_VALUE_INVALID"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.startsWith(message)))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(bad))));
        assertThat(confirmations.findByChequeIdAndFieldOrderByVersionDesc(id, field)).isEmpty(); // nothing stored
    }

    @Test
    void blankCorrectionAsksForAValue() throws Exception {
        send(chequeWithAllEight(), "BANK_NAME", "CORRECT", "  ", 0, "operator").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Enter a value to save, or use Cannot read."));
    }

    @Test
    void confirmAsReadAndCannotReadWorkForTheNewFields() throws Exception {
        UUID id = chequeWithAllEight();
        for (String f : List.of("AMOUNT_WORDS", "BANK_NAME", "CHEQUE_NUMBER", "IFSC")) {
            send(id, f, "CONFIRM_AS_READ", null, 0, "operator").andExpect(status().isOk()).andExpect(jsonPath("$.current.status").value("CONFIRMED_AS_READ"));
        }
        send(id, "IFSC", "MARK_UNREADABLE", null, 1, "operator").andExpect(status().isOk())
                .andExpect(jsonPath("$.current.status").value("MARKED_UNREADABLE")).andExpect(jsonPath("$.ocr.value").value("UTIB0MOCK01"));
    }

    @Test
    void permissionsAreUnchanged() throws Exception {
        UUID id = chequeWithAllEight();
        send(id, "IFSC", "CORRECT", "ICIC0001234", 0, "reviewer").andExpect(status().isForbidden());
        send(id, "IFSC", "CORRECT", "ICIC0001234", 0, "admin").andExpect(status().isForbidden());
        confirmations(id, "admin");
        confirmations(id, "reviewer");
        mvc.perform(get("/api/v1/cheques/" + id + "/confirmations/IFSC/history").header("Authorization", t.token("operator"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/cheques/" + id + "/confirmations/IFSC/history").header("Authorization", t.token("reviewer"))).andExpect(status().isOk());
        send(id, "NOPE", "CORRECT", "x", 0, "operator").andExpect(status().isBadRequest());
    }
}
