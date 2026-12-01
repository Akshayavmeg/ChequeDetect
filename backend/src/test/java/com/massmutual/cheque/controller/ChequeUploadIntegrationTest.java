package com.massmutual.cheque.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.config.StorageProperties;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.UserRepository;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/** M2: upload validation, storage, persistence, audit and role permissions through the real filter chain. */
@SpringBootTest
@AutoConfigureMockMvc
class ChequeUploadIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private ChequeRepository chequeRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private StorageProperties storageProperties;

    @BeforeEach
    void seed() {
        clean();
        for (Role r : Role.values()) {
            String n = r.name().toLowerCase() + ".demo";
            userRepository.save(new User(n, n + "@massmutual.test", passwordEncoder.encode("Massmutual@123"), r));
        }
    }

    @AfterEach
    void clean() {
        // cheques reference users, so they go first (AuthIntegrationTest shares this H2 database)
        chequeRepository.deleteAll();
        auditLogRepository.deleteAll();
        userRepository.deleteAll();
    }

    // ---- happy paths -------------------------------------------------------------------------

    @Test
    void operatorUploadsJpegAndItIsStoredPersistedAndAudited() throws Exception {
        byte[] jpeg = image("jpg");
        upload("operator", "scan.jpg", "image/jpeg", jpeg)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status", is("UPLOADED")))
                .andExpect(jsonPath("$.contentType", is("image/jpeg")))
                .andExpect(jsonPath("$.originalFilename", is("scan.jpg")))
                .andExpect(jsonPath("$.uploadedBy", is("operator.demo")))
                .andExpect(jsonPath("$.fileSizeBytes", is(jpeg.length)))
                .andExpect(content().string(not(containsString("imagePath"))));

        Cheque saved = chequeRepository.findAll().get(0);
        Path onDisk = Path.of(storageProperties.root()).resolve(saved.getImagePath());
        assertThat(Files.readAllBytes(onDisk)).isEqualTo(jpeg);
        assertThat(saved.getImagePath()).endsWith(".jpg").doesNotContain("scan");
        assertThat(saved.getFileSha256()).hasSize(64);
        assertThat(auditLogRepository.findAll()).singleElement().satisfies(a -> {
            assertThat(a.getAction()).isEqualTo("CHEQUE_UPLOADED");
            assertThat(a.getEntityId()).isEqualTo(saved.getId());
            assertThat(a.getPerformedBy()).isNotNull();
        });
    }

    @Test
    void operatorUploadsPng() throws Exception {
        upload("operator", "c.png", "image/png", image("png"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.contentType", is("image/png")));
    }

    @Test
    void operatorUploadsPdf() throws Exception {
        upload("operator", "c.pdf", "application/pdf", pdf())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.contentType", is("application/pdf")));
    }

    @Test
    void storedTypeComesFromBytesNotFromClientHeaderOrName() throws Exception {
        upload("operator", "photo.pdf", "application/pdf", image("png"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.contentType", is("image/png")));
        assertThat(chequeRepository.findAll().get(0).getImagePath()).endsWith(".png");
    }

    @Test
    void traversalFilenameNeverReachesTheFilesystem() throws Exception {
        upload("operator", "../../../evil.png", "image/png", image("png"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.originalFilename", is("evil.png")));
        Cheque saved = chequeRepository.findAll().get(0);
        assertThat(saved.getImagePath()).doesNotContain("..").doesNotContain("evil");
        assertThat(Path.of(storageProperties.root()).resolve(saved.getImagePath()).toRealPath())
                .startsWith(Path.of(storageProperties.root()).toRealPath());
    }

    // ---- rejections --------------------------------------------------------------------------

    @Test
    void textFileRenamedAsJpegIsRejected() throws Exception {
        upload("operator", "x.jpg", "image/jpeg", "just text".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("UNSUPPORTED_FILE_TYPE")));
        assertNothingSaved();
    }

    @Test
    void executableDisguisedAsPngIsRejected() throws Exception {
        upload("operator", "x.png", "image/png", new byte[] {'M', 'Z', (byte) 0x90, 0, 3, 0, 0, 0})
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("UNSUPPORTED_FILE_TYPE")));
        assertNothingSaved();
    }

    @Test
    void emptyFileIsRejected() throws Exception {
        upload("operator", "e.jpg", "image/jpeg", new byte[0])
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("INVALID_FILE")));
        assertNothingSaved();
    }

    @Test
    void corruptedJpegIsRejected() throws Exception {
        byte[] good = image("jpg");
        byte[] bad = new byte[good.length];
        System.arraycopy(good, 0, bad, 0, 20); // valid start, garbage afterwards
        upload("operator", "bad.jpg", "image/jpeg", bad)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("INVALID_FILE")));
        assertNothingSaved();
    }

    @Test
    void truncatedPngIsRejected() throws Exception {
        byte[] good = image("png");
        byte[] cut = java.util.Arrays.copyOf(good, good.length / 2);
        upload("operator", "cut.png", "image/png", cut)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("INVALID_FILE")));
        assertNothingSaved();
    }

    @Test
    void pdfWithoutEofTrailerIsRejected() throws Exception {
        upload("operator", "t.pdf", "application/pdf", "%PDF-1.4\n1 0 obj<<>>endobj\n".getBytes(StandardCharsets.US_ASCII))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("INVALID_FILE")));
        assertNothingSaved();
    }

    @Test
    void fileOverTenMegabytesIsRejected() throws Exception {
        byte[] big = new byte[10 * 1024 * 1024 + 1];
        byte[] png = image("png");
        System.arraycopy(png, 0, big, 0, Math.min(png.length, 64));
        upload("operator", "big.png", "image/png", big)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("FILE_TOO_LARGE")));
        assertNothingSaved();
    }

    @Test
    void requestWithoutFilePartIsRejectedWith400() throws Exception {
        mockMvc.perform(multipart("/api/v1/cheques").header("Authorization", "Bearer " + token("operator")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("INVALID_FILE")));
    }

    // ---- permissions -------------------------------------------------------------------------

    @Test
    void administratorCannotUpload_roleSeparation() throws Exception {
        upload("admin", "c.png", "image/png", image("png"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode", is("ACCESS_DENIED")));
        assertNothingSaved();
    }

    @Test
    void reviewerCannotUpload() throws Exception {
        upload("reviewer", "c.png", "image/png", image("png"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode", is("ACCESS_DENIED")));
        assertNothingSaved();
    }

    @Test
    void uploadWithoutTokenIs401() throws Exception {
        mockMvc.perform(multipart("/api/v1/cheques").file(new MockMultipartFile("file", "c.png", "image/png", image("png"))))
                .andExpect(status().isUnauthorized());
        assertNothingSaved();
    }

    @Test
    void allThreeRolesCanListAndFetchRecords() throws Exception {
        upload("operator", "a.png", "image/png", image("png")).andExpect(status().isCreated());
        String id = chequeRepository.findAll().get(0).getId().toString();
        for (String role : new String[] {"admin", "operator", "reviewer"}) {
            mockMvc.perform(get("/api/v1/cheques").header("Authorization", "Bearer " + token(role)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", hasSize(1)))
                    .andExpect(jsonPath("$.totalElements", is(1)))
                    .andExpect(jsonPath("$.content[0].uploadedBy", is("operator.demo")));
            mockMvc.perform(get("/api/v1/cheques/" + id).header("Authorization", "Bearer " + token(role)))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void listWithoutTokenIs401AndUnknownIdIs404() throws Exception {
        mockMvc.perform(get("/api/v1/cheques")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/cheques/" + UUID.randomUUID()).header("Authorization", "Bearer " + token("admin")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode", is("NOT_FOUND")));
    }

    // ---- helpers -----------------------------------------------------------------------------

    private ResultActions upload(String role, String filename, String contentType, byte[] bytes) throws Exception {
        return mockMvc.perform(
                multipart("/api/v1/cheques")
                        .file(new MockMultipartFile("file", filename, contentType, bytes))
                        .header("Authorization", "Bearer " + token(role)));
    }

    private void assertNothingSaved() {
        assertThat(chequeRepository.count()).isZero();
        assertThat(auditLogRepository.count()).isZero();
    }

    private String token(String role) throws Exception {
        String body =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"username\":\"" + role + ".demo@massmutual.test\",\"password\":\"Massmutual@123\"}"))
                        .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("accessToken").asText();
    }

    private static byte[] image(String format) throws Exception {
        BufferedImage img = new BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 400; x++) for (int y = 0; y < 200; y++) img.setRGB(x, y, (x * 31 + y * 17) * 2654435 & 0xFFFFFF);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, format, out);
        return out.toByteArray();
    }

    private static byte[] pdf() {
        return "%PDF-1.4\n1 0 obj<</Type/Catalog>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
    }
}
