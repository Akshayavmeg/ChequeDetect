package com.massmutual.cheque.fielddetect;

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

/** Port to the isolated field-localisation service, so the workflow can be tested without a network. */
public interface FieldDetectClient {
    String detect(byte[] file);
}

/** Calls POST /ai/v1/fields/detect. Lazy: nothing is built or contacted while the feature is disabled. The key is never logged or returned. */
@Component
class RestFieldDetectClient implements FieldDetectClient {
    private static final Pattern CODE = Pattern.compile("\"detail\"\\s*:\\s*\"([A-Z_]{1,40})\"");
    private final FieldDetectProperties props;
    private volatile RestClient client;

    RestFieldDetectClient(FieldDetectProperties props) { this.props = props; }

    private RestClient client() {
        if (client == null) {
            synchronized (this) {
                if (client == null) {
                    if (props.baseUrl() == null || props.baseUrl().isBlank() || props.apiKey() == null || props.apiKey().isBlank()) throw new OcrClientException("FIELD_DETECT_NOT_CONFIGURED");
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
    public String detect(byte[] file) {
        RestClient c = client();
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(file) { @Override public String getFilename() { return "cheque"; } });
        try {
            String json = c.post().uri("/ai/v1/fields/detect").header("X-Internal-Api-Key", props.apiKey()).contentType(MediaType.MULTIPART_FORM_DATA).body(body).retrieve().body(String.class);
            if (json == null || json.length() > 2_000_000) throw new OcrClientException("FIELD_DETECT_RESPONSE_INVALID");
            return json;
        } catch (HttpStatusCodeException e) {
            int s = e.getStatusCode().value();
            if (s == 401 || s == 403) throw new OcrClientException("FIELD_DETECT_AUTH_FAILED");
            if (s == 502 || s == 503) throw new OcrClientException("FIELD_DETECT_UNAVAILABLE");
            if (s == 504) throw new OcrClientException("FIELD_DETECT_TIMEOUT");
            if (s >= 400 && s < 500) { var m = CODE.matcher(e.getResponseBodyAsString()); throw new OcrClientException("FIELD_DETECT_REJECTED_" + (m.find() ? m.group(1) : "REQUEST")); }
            throw new OcrClientException("FIELD_DETECT_ERROR");
        } catch (ResourceAccessException e) {
            boolean timeout = e.getCause() instanceof HttpTimeoutException || (e.getCause() != null && e.getCause().getClass().getSimpleName().contains("Timeout"));
            throw new OcrClientException(timeout ? "FIELD_DETECT_TIMEOUT" : "FIELD_DETECT_UNAVAILABLE");
        } catch (OcrClientException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new OcrClientException("FIELD_DETECT_ERROR");
        }
    }
}
