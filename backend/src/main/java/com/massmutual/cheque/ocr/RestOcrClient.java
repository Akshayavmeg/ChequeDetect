package com.massmutual.cheque.ocr;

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

/** Calls POST /ai/v1/ocr/extract with the shared internal key. The key never leaves this class (not logged, not returned). */
@Component
public class RestOcrClient implements OcrClient {

    private static final Pattern CODE = Pattern.compile("\"errorCode\"\\s*:\\s*\"([A-Z_]{1,40})\"");
    private static final int MAX_RESPONSE_CHARS = 5_000_000;

    private final RestClient client;
    private final String apiKey;

    public RestOcrClient(AiServiceProperties props) {
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1) // uvicorn (h11) rejects the JDK's default h2c upgrade attempt
                .connectTimeout(Duration.ofMillis(props.connectTimeoutMs())).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofMillis(props.readTimeoutMs()));
        this.client = RestClient.builder().baseUrl(props.baseUrl()).requestFactory(factory).build();
        this.apiKey = props.apiKey();
    }

    @Override
    public String extract(byte[] file) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new OcrClientException("AI_SERVICE_NOT_CONFIGURED");
        }
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(file) {
            @Override
            public String getFilename() { return "cheque"; } // never the client's file name
        });
        try {
            String json = client.post()
                    .uri("/ai/v1/ocr/extract")
                    .header("X-Internal-Api-Key", apiKey)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            if (json == null || json.length() > MAX_RESPONSE_CHARS) throw new OcrClientException("AI_RESPONSE_INVALID");
            return json;
        } catch (HttpStatusCodeException e) {
            int s = e.getStatusCode().value();
            if (s == 401 || s == 403) throw new OcrClientException("AI_SERVICE_AUTH_FAILED");
            if (s == 503 || s == 502) throw new OcrClientException("AI_SERVICE_UNAVAILABLE");
            if (s == 504) throw new OcrClientException("AI_SERVICE_TIMEOUT");
            if (s >= 400 && s < 500) { // the AI service refused this file: pass its code on (e.g. UNREADABLE_FILE, TOO_MANY_PAGES)
                var m = CODE.matcher(e.getResponseBodyAsString());
                throw new OcrClientException("AI_REJECTED_" + (m.find() ? m.group(1) : "FILE"));
            }
            throw new OcrClientException("AI_SERVICE_ERROR");
        } catch (ResourceAccessException e) {
            boolean timeout = e.getCause() instanceof HttpTimeoutException || (e.getCause() != null && e.getCause().getClass().getSimpleName().contains("Timeout"));
            throw new OcrClientException(timeout ? "AI_SERVICE_TIMEOUT" : "AI_SERVICE_UNAVAILABLE");
        } catch (OcrClientException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new OcrClientException("AI_SERVICE_ERROR");
        }
    }
}
