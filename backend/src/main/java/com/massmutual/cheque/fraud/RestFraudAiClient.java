package com.massmutual.cheque.fraud;

import com.massmutual.cheque.config.AiServiceProperties;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.regex.Pattern;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/** Calls /ai/v1/fraud/* on the internal AI service with the shared key (never logged, never returned). HTTP/1.1 like the OCR client. */
@Component
public class RestFraudAiClient implements FraudAiClient {

    private static final Pattern CODE = Pattern.compile("\"errorCode\"\\s*:\\s*\"([A-Z_]{1,40})\"");
    private static final int MAX_RESPONSE_CHARS = 2_000_000;

    private final RestClient client;
    private final String apiKey;

    public RestFraudAiClient(AiServiceProperties props) {
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(props.connectTimeoutMs())).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofMillis(props.readTimeoutMs()));
        this.client = RestClient.builder().baseUrl(props.baseUrl()).requestFactory(factory).build();
        this.apiKey = props.apiKey();
    }

    @Override
    public String integrity(byte[] file) {
        return post("/ai/v1/fraud/integrity", file, null);
    }

    @Override
    public String signatureAssess(byte[] file, String boxesJson) {
        return post("/ai/v1/fraud/signature/assess", file, boxesJson);
    }

    private String post(String path, byte[] file, String boxes) {
        if (apiKey == null || apiKey.isBlank()) throw new FraudAiException("AI_SERVICE_NOT_CONFIGURED");
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(file) {
            @Override public String getFilename() { return "cheque"; }
        });
        if (boxes != null) body.add("boxes", boxes);
        try {
            String json = client.post().uri(path).header("X-Internal-Api-Key", apiKey).contentType(MediaType.MULTIPART_FORM_DATA).body(body).retrieve().body(String.class);
            if (json == null || json.length() > MAX_RESPONSE_CHARS) throw new FraudAiException("AI_RESPONSE_INVALID");
            return json;
        } catch (HttpStatusCodeException e) {
            int s = e.getStatusCode().value();
            if (s == 401 || s == 403) throw new FraudAiException("AI_SERVICE_AUTH_FAILED");
            if (s == 502 || s == 503) throw new FraudAiException("AI_SERVICE_UNAVAILABLE");
            if (s == 504) throw new FraudAiException("AI_SERVICE_TIMEOUT");
            if (s >= 400 && s < 500) {
                var m = CODE.matcher(e.getResponseBodyAsString());
                throw new FraudAiException("AI_REJECTED_" + (m.find() ? m.group(1) : "FILE"));
            }
            throw new FraudAiException("AI_SERVICE_ERROR");
        } catch (ResourceAccessException e) {
            boolean timeout = e.getCause() instanceof HttpTimeoutException || (e.getCause() != null && e.getCause().getClass().getSimpleName().contains("Timeout"));
            throw new FraudAiException(timeout ? "AI_SERVICE_TIMEOUT" : "AI_SERVICE_UNAVAILABLE");
        } catch (FraudAiException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new FraudAiException("AI_SERVICE_ERROR");
        }
    }
}
