package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.anomaly.AnomalyData;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import com.massmutual.cheque.validation.banking.MockBankingTestDb;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * M7 Stage 2: the read-only AnomalyData port against the real JPA mappings (H2) and the real M5 flow. Lives in the validation test package only to
 * reuse that package's fixture helper. Invented rows and the approved mock accounts; generic numeric values; no cheque image, no IDRBT.
 * The central guarantee: an OCR amount reading can never enter a baseline, only an operator-confirmed value can.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "app.banking.provider=mock")
@Import(TestClockConfig.class)
class AnomalyDataIntegrationTest {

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
    @Autowired DataSource dataSource;
    @Autowired AnomalyData data;

    ValidationTestSupport t;
    int seq;
    static final String ACC_A = "999900000001";
    static final String ACC_B = "999900000002";

    @BeforeEach
    void setUp() throws Exception {
        t = new ValidationTestSupport(mvc, mapper, users, cheques, extractions, confirmations, runs, results, audit, encoder, tx);
        t.seedUsers();
        try (Connection c = dataSource.getConnection()) {
            MockBankingTestDb.reset(c);
        }
        seq = 0;
    }

    @AfterEach
    void tearDown() { t.clean(); }

    // ---- fixtures -----------------------------------------------------------------------------------------------
    private String payload(String account, String ocrAmount) throws Exception {
        String p = t.payload("1000" + (++seq), 0.97, "AXIS BANK", "UTIB0MOCK01", 0.98, account, "Test Payee Alpha", "2026-11-20", List.of());
        if (ocrAmount == null) return p;
        ObjectNode root = (ObjectNode) mapper.readTree(p);
        ObjectNode f = (ObjectNode) root.get("fields").get("amountNumeric");
        f.put("value", ocrAmount);
        f.put("confidence", 0.8);
        f.put("status", "DETECTED");
        return mapper.writeValueAsString(root);
    }

    private void confirm(UUID id, String field, String action, String value, int version) throws Exception {
        String body = value == null ? "{\"action\":\"%s\",\"expectedVersion\":%d}".formatted(action, version)
                : "{\"action\":\"%s\",\"value\":\"%s\",\"expectedVersion\":%d}".formatted(action, value, version);
        mvc.perform(put("/api/v1/cheques/" + id + "/confirmations/" + field).header("Authorization", t.token("operator"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
    }

    /** A cheque of {@code account} whose OCR read {@code ocrAmount}; M5 validated when {@code validate}. The amount is NOT confirmed here. */
    private UUID cheque(char sha, String account, String ocrAmount, boolean validate) throws Exception {
        UUID id = t.cheque(ValidationTestSupport.sha(sha), payload(account, ocrAmount), true);
        if (validate) {
            confirm(id, "ACCOUNT_NUMBER", "CONFIRM_AS_READ", null, 0);
            mvc.perform(post("/api/v1/cheques/" + id + "/validation").header("Authorization", t.token("operator"))).andExpect(status().isOk());
        }
        return id;
    }

    private static final OffsetDateTime LATER = OffsetDateTime.now().plusDays(1);

    // ---- unconfirmed OCR amounts can never enter the history ---------------------------------------------------------
    @Test
    void anOcrAmountThatWasNeverConfirmedIsNeitherTheChequesAmountNorPartOfAnyBaseline() throws Exception {
        UUID subject = cheque('a', ACC_A, "100", true);
        UUID unconfirmed = cheque('b', ACC_A, "9999", true);            // OCR read 9999, nobody confirmed it
        UUID confirmed = cheque('c', ACC_A, "150", true);
        confirm(confirmed, "AMOUNT", "CONFIRM_AS_READ", null, 0);

        assertThat(data.confirmedAmount(unconfirmed)).isEmpty();
        assertThat(data.confirmedAmount(subject)).isEmpty();
        List<AnomalyData.BaselineRecord> b = data.baseline(subject, data.resolvedAccount(subject).orElseThrow(), LATER, 50);
        assertThat(b).extracting(AnomalyData.BaselineRecord::chequeId).containsExactly(confirmed);
        assertThat(b).extracting(AnomalyData.BaselineRecord::amount).noneMatch(a -> a.compareTo(new BigDecimal("9999")) == 0);
    }

    @Test
    void theConfirmedValueIsReturned_neverTheOcrReading() throws Exception {
        UUID subject = cheque('a', ACC_A, null, true);
        UUID other = cheque('b', ACC_A, "9999", true);                   // OCR says 9999 ...
        confirm(other, "AMOUNT", "CORRECT", "150.5", 0);                 // ... the operator says 150.50
        AnomalyData.BaselineRecord r = data.baseline(subject, data.resolvedAccount(subject).orElseThrow(), LATER, 50).get(0);
        assertThat(r.amount()).isEqualByComparingTo("150.50");
        assertThat(data.confirmedAmount(other).orElseThrow().amount()).isEqualByComparingTo("150.50");
    }

    @Test
    void unreadableAndUnresolvedAndOtherAccountAndTheSubjectItselfAreExcluded() throws Exception {
        UUID subject = cheque('a', ACC_A, null, true);
        confirm(subject, "AMOUNT", "CORRECT", "500", 0);                 // the subject's own amount is never its own baseline
        UUID unreadable = cheque('b', ACC_A, "70", true);
        confirm(unreadable, "AMOUNT", "MARK_UNREADABLE", null, 0);
        UUID noRun = cheque('c', ACC_A, "80", false);                    // amount confirmed but M5 never resolved an account
        confirm(noRun, "AMOUNT", "CORRECT", "80", 0);
        UUID otherAccount = cheque('d', ACC_B, "90", true);
        confirm(otherAccount, "AMOUNT", "CORRECT", "90", 0);
        UUID good = cheque('e', ACC_A, "110", true);
        confirm(good, "AMOUNT", "CORRECT", "110", 0);

        String acct = data.resolvedAccount(subject).orElseThrow();
        assertThat(data.resolvedAccount(noRun)).isEmpty();
        assertThat(data.resolvedAccount(otherAccount)).isPresent().isNotEqualTo(java.util.Optional.of(acct));
        assertThat(data.confirmedAmount(unreadable)).isEmpty();
        assertThat(data.baseline(subject, acct, LATER, 50)).extracting(AnomalyData.BaselineRecord::chequeId).containsExactly(good);
    }

    @Test
    void onlyTheCurrentVersionCountsOnce_andTheCutoffAndLimitAreHonoured() throws Exception {
        UUID subject = cheque('a', ACC_A, null, true);
        UUID c1 = cheque('b', ACC_A, "10", true);
        confirm(c1, "AMOUNT", "CORRECT", "1000", 0);
        confirm(c1, "AMOUNT", "CORRECT", "2000", 1);                      // supersedes 1000: only 2000 may appear, once
        UUID c2 = cheque('c', ACC_A, "20", true);
        confirm(c2, "AMOUNT", "CORRECT", "300", 0);
        String acct = data.resolvedAccount(subject).orElseThrow();

        List<AnomalyData.BaselineRecord> all = data.baseline(subject, acct, LATER, 50);
        assertThat(all).extracting(AnomalyData.BaselineRecord::amount).extracting(BigDecimal::toPlainString).containsExactlyInAnyOrder("2000.00", "300.00");
        assertThat(all.get(0).confirmedAt()).isAfterOrEqualTo(all.get(1).confirmedAt());        // newest first
        assertThat(data.baseline(subject, acct, LATER, 1)).hasSize(1);
        assertThat(data.baseline(subject, acct, OffsetDateTime.now().minusDays(1), 50)).isEmpty(); // nothing was confirmed before that moment
        assertThat(data.baseline(subject, acct, LATER, 0)).isEmpty();
        assertThat(data.baseline(subject, null, LATER, 50)).isEmpty();
        assertThat(data.baseline(subject, "no-such-account", LATER, 50)).isEmpty();
    }

    // ---- read-only -------------------------------------------------------------------------------------------------
    @Test
    void usingThePortChangesNothing() throws Exception {
        UUID subject = cheque('a', ACC_A, null, true);
        UUID other = cheque('b', ACC_A, "150", true);
        confirm(other, "AMOUNT", "CONFIRM_AS_READ", null, 0);
        long cheques0 = cheques.count(), conf0 = confirmations.count(), audit0 = audit.count(), runs0 = runs.count(), ocr0 = extractions.count();
        String payloadBefore = extractions.findByChequeId(other).orElseThrow().getPayload();

        String acct = data.resolvedAccount(subject).orElseThrow();
        for (int i = 0; i < 3; i++) {
            data.baseline(subject, acct, LATER, 50);
            data.confirmedAmount(other);
            data.resolvedAccount(other);
        }
        assertThat(new long[] {cheques.count(), confirmations.count(), audit.count(), runs.count(), extractions.count()}).containsExactly(cheques0, conf0, audit0, runs0, ocr0);
        assertThat(extractions.findByChequeId(other).orElseThrow().getPayload()).isEqualTo(payloadBefore);
    }

    // ---- Stage 3 reads: dates, payees, reference list -------------------------------------------------------------
    @Test
    void confirmedDatesAndPayeesComeOnlyFromConfirmedValues_ofTheSameAccount() throws Exception {
        UUID subject = cheque('a', ACC_A, null, true);
        UUID confirmedBoth = cheque('b', ACC_A, null, true);
        confirm(confirmedBoth, "CHEQUE_DATE", "CORRECT", "2026-10-05", 0);
        confirm(confirmedBoth, "PAYEE_NAME", "CORRECT", "  some   Payee ", 0);
        UUID ocrOnly = cheque('c', ACC_A, null, true);                    // OCR read a date and a payee, nobody confirmed them
        UUID otherAccount = cheque('d', ACC_B, null, true);
        confirm(otherAccount, "CHEQUE_DATE", "CORRECT", "2026-10-06", 0);
        confirm(otherAccount, "PAYEE_NAME", "CORRECT", "Other Account Payee", 0);
        String acct = data.resolvedAccount(subject).orElseThrow();

        assertThat(data.datedHistory(subject, acct, LATER, 50)).extracting(AnomalyData.DatedRecord::chequeId).containsExactly(confirmedBoth);
        assertThat(data.datedHistory(subject, acct, LATER, 50).get(0).date()).isEqualTo(java.time.LocalDate.of(2026, 10, 5));
        assertThat(data.payeeHistory(subject, acct, LATER, 50)).extracting(AnomalyData.PayeeRecord::payee).containsExactly("SOME PAYEE");   // normalised
        assertThat(data.confirmedDate(ocrOnly)).isEmpty();
        assertThat(data.confirmedPayee(ocrOnly)).isEmpty();
        assertThat(data.confirmedPayee(confirmedBoth).orElseThrow().payee()).isEqualTo("SOME PAYEE");
        assertThat(data.datedHistory(subject, acct, OffsetDateTime.now().minusDays(1), 50)).isEmpty();
        assertThat(data.payeeHistory(subject, null, LATER, 50)).isEmpty();
    }

    @Test
    void theReferencePayeeListComesFromTheBankingProvider_normalised_andIsEmptyWhenThereIsNone() throws Exception {
        UUID a = cheque('a', ACC_A, null, true);
        UUID b = cheque('b', ACC_B, null, true);
        assertThat(data.referencePayees(data.resolvedAccount(a).orElseThrow())).contains(java.util.Set.of("TEST PAYEE ALPHA", "TEST PAYEE BETA"));
        assertThat(data.referencePayees(data.resolvedAccount(b).orElseThrow())).contains(java.util.Set.of());     // a list exists and is empty
        assertThat(data.referencePayees(null)).isEmpty();
    }
}
