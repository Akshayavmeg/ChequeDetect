package com.massmutual.cheque.fielddetect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.massmutual.cheque.ocr.OcrClientException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** A response produced by the real field-detect service (fake detector) must pass the backend's strict validator: the two sides of the contract agree. */
class ServiceContractTest {
    final ObjectMapper mapper = new ObjectMapper();
    final FieldDetectValidator validator = new FieldDetectValidator(mapper);

    String fixture() throws Exception { return Files.readString(Path.of("src/test/resources/fielddetect/service_response_fake.json"), StandardCharsets.UTF_8); }

    @Test
    void serviceResponsePassesTheBackendValidator() throws Exception {
        String json = fixture();
        var n = validator.validate(json, mapper.readTree(json).get("imageSha256").asString());
        assertThat(n.get("detections")).hasSize(5);
        assertThat(n.get("model").get("name").asString()).isEqualTo("fake-test-detector");
    }

    @Test
    void aWrongImageHashIsRefused() throws Exception {
        assertThatThrownBy(() -> validator.validate(fixture(), "f".repeat(64))).isInstanceOf(OcrClientException.class);
    }
}
