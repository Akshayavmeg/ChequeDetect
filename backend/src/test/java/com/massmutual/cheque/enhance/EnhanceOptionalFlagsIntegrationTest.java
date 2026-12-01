package com.massmutual.cheque.enhance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.enhance.EnhanceTestSupport.FakeClient;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.storage.FileStorageService;
import java.util.UUID;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** The two OPTIONAL parts are separate flags: only when they are switched on does the backend ask for the image variants and the Tesseract fallback. */
@SpringBootTest(properties = {"app.ocr.enhance.enabled=true", "app.ocr.enhance.preprocessing-enabled=true", "app.ocr.enhance.tesseract-enabled=true",
        "app.ocr.enhance.variants=original,deskew,denoise,contrast,adaptive,combined", "app.ocr.enhance.base-url=http://localhost:1", "app.ocr.enhance.api-key=test-key"})
@AutoConfigureMockMvc
@Import(EnhanceOptionalFlagsIntegrationTest.Fake.class)
class EnhanceOptionalFlagsIntegrationTest {
    @TestConfiguration
    static class Fake {
        @Bean @Primary FakeClient fakeEnhanceClient() { return new FakeClient(); }
    }

    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired ChequeRepository cheques; @Autowired OcrExtractionRepository extractions;
    @Autowired ChequeFieldConfirmationRepository confirmations; @Autowired AuditLogRepository audit; @Autowired PasswordEncoder encoder; @Autowired PlatformTransactionManager tx;
    @Autowired FileStorageService storage; @Autowired FakeClient fake;
    EnhanceTestSupport t;

    @BeforeEach
    void setUp() { t = new EnhanceTestSupport(mvc, mapper, users, cheques, extractions, confirmations, audit, encoder, tx, storage); t.seedUsers(); fake.behaviour = f -> t.json(t.response(EnhanceTestSupport.sha(f), "RANKED")); }

    @AfterEach
    void tearDown() { t.clean(); }

    @Test
    void withBothOptionalFlagsOnTheServiceIsAskedForTheVariantsAndTheFallback() throws Exception {
        UUID id = t.cheque(true);
        mvc.perform(post("/api/v1/cheques/" + id + "/ocr-enhancement").header("Authorization", t.token("operator"))).andExpect(status().isOk());
        assertThat(fake.lastVariants).containsExactly("original", "deskew", "denoise", "contrast", "adaptive", "combined");
        assertThat(fake.lastTesseract).isTrue();
        assertThat(confirmations.count()).isZero();
    }
}
