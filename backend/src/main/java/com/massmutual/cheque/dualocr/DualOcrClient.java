package com.massmutual.cheque.dualocr;

import com.massmutual.cheque.ocr.OcrClientException;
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

/** Port to the experimental Dual-OCR service, so the workflow can be tested without a network. */
public interface DualOcrClient {
    /** @return the service's JSON response @throws OcrClientException with a stable error code */
    String extract(byte[] file);
}

/** Calls POST /ai/v1/ocr/dual on the isolated experimental service. Lazy: nothing is built or contacted while the feature is disabled. The key is never logged or returned. */
@Component
class RestDualOcrClient implements DualOcrClient {
    private static final Pattern CODE = Pattern.compile("\"detail\"\\s*:\\s*\"([A-Z_]{1,40})\"");
    private static final int MAX_RESPONSE_CHARS = 10_000_000;
    private final DualOcrProperties props;
    private volatile RestClient client;

    RestDualOcrClient(DualOcrProperties props) { this.props = props; }

    private RestClient client() {
        if (client == null) {
            synchronized (this) {
                if (client == null) {
                    if (props.baseUrl() == null || props.baseUrl().isBlank() || props.apiKey() == null || props.apiKey().isBlank()) {
                        throw new OcrClientException("DUAL_OCR_NOT_CONFIGURED");
                    }
                    HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(props.connectTimeoutMs())).build();
                    JdkClientHttpRequestFactory f = new JdkClientHttpRequestFactory(http);
                    f.setReadTimeout(Duration.ofMillis(props.readTimeoutMs()));
                    client = RestClient.builder().baseUrl(props.baseUrl()).requestFactory(f).build();
                }
            }
        }
        return client;
    }

    @Override
    public String extract(byte[] file) {
        RestClient c = client();
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(file) {
            @Override
            public String getFilename() { return "cheque"; }
        });
        try {
            String json = c.post().uri("/ai/v1/ocr/dual").header("X-Internal-Api-Key", props.apiKey()).contentType(MediaType.MULTIPART_FORM_DATA).body(body).retrieve().body(String.class);
            if (json == null || json.length() > MAX_RESPONSE_CHARS) throw new OcrClientException("DUAL_RESPONSE_INVALID");
            return json;
        } catch (HttpStatusCodeException e) {
            int s = e.getStatusCode().value();
            if (s == 401 || s == 403) throw new OcrClientException("DUAL_SERVICE_AUTH_FAILED");
            if (s == 502 || s == 503) throw new OcrClientException("DUAL_SERVICE_UNAVAILABLE");
            if (s == 504) throw new OcrClientException("DUAL_SERVICE_TIMEOUT");
            if (s >= 400 && s < 500) {
                var m = CODE.matcher(e.getResponseBodyAsString());
                throw new OcrClientException("DUAL_REJECTED_" + (m.find() ? m.group(1) : "FILE"));
            }
            throw new OcrClientException("DUAL_SERVICE_ERROR");
        } catch (ResourceAccessException e) {
            boolean timeout = e.getCause() instanceof HttpTimeoutException || (e.getCause() != null && e.getCause().getClass().getSimpleName().contains("Timeout"));
            throw new OcrClientException(timeout ? "DUAL_SERVICE_TIMEOUT" : "DUAL_SERVICE_UNAVAILABLE");
        } catch (OcrClientException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new OcrClientException("DUAL_SERVICE_ERROR");
        }
    }
}
