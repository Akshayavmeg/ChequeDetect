package com.massmutual.cheque.ocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OcrResponseValidatorTest {

    private static final String SHA = "a".repeat(64);
    private final OcrResponseValidator v = new OcrResponseValidator(JsonMapper.builder().build());

    private void rejects(String json) {
        assertThatThrownBy(() -> v.validate(json, SHA)).isInstanceOf(OcrClientException.class).hasMessage("AI_RESPONSE_INVALID");
    }

    @Test
    void acceptsAWellFormedResponse() {
        assertThat(v.validate(OcrTestSupport.valid(SHA, true, "PAYEE_NOT_DETECTED"), SHA).get("pageCount").asInt()).isEqualTo(1);
    }

    @Test
    void rejectsAResultForADifferentFile() {
        rejects(OcrTestSupport.valid("b".repeat(64), false, null));
    }

    @Test
    void rejectsGarbageAndNonObjects() {
        rejects("not json");
        rejects("[]");
        rejects("{}");
        rejects("");
    }

    @Test
    void rejectsAnyDecisionOrUnknownKey() { // the AI service must not be able to approve/reject
        String ok = OcrTestSupport.valid(SHA, false, null);
        rejects(ok.replaceFirst("\\{", "{\"decision\":\"APPROVED\","));
        rejects(ok.replaceFirst("\\{", "{\"fraudScore\":0.1,"));
        rejects(ok.replace("\"verification\":\"EVALUATED_RULE\"", "\"verification\":\"EVALUATED_RULE\",\"approved\":true"));
    }

    @Test
    void rejectsMalformedFieldValues() {
        String ok = OcrTestSupport.valid(SHA, false, null);
        rejects(ok.replace("\"123456\"", "\"12345\""));       // cheque number must be exactly 6 digits
        rejects(ok.replace("UTIB0001234", "UTIBO001234"));      // strict IFSC only (letter O in 5th position)
        rejects(ok.replace("AXIS BANK", "HDFC BANK"));          // only the four supported banks may be named
        rejects(ok.replace("\"confidence\":0.97", "\"confidence\":1.5"));
        rejects(ok.replace("\"status\":\"DETECTED\"", "\"status\":\"MAYBE\""));
    }

    @Test
    void rejectsAValueWithoutADetectedStatus() { // values are never invented
        String ok = OcrTestSupport.valid(SHA, false, null);
        rejects(ok.replaceFirst("\"value\":null,\"confidence\":null,\"status\":\"NOT_FOUND\"", "\"value\":\"x\",\"confidence\":null,\"status\":\"NOT_FOUND\""));
    }

    @Test
    void rejectsInconsistentReviewRecommendation() {
        rejects(OcrTestSupport.valid(SHA, false, "SOME_REASON"));
        rejects(OcrTestSupport.valid(SHA, true, null));
        rejects(OcrTestSupport.valid(SHA, true, "bad reason!"));
    }
}
