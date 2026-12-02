package com.massmutual.cheque.signature;

import com.massmutual.cheque.config.AiServiceProperties;
import com.massmutual.cheque.exception.ApiException;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/** Calls POST /ai/v1/signature/analyze with the shared internal key (never logged or returned). The base URL defaults to the AI service's. */
@Component
public class RestSignatureClient implements SignatureClient {

    private static final int MAX_RESPONSE_CHARS = 8_000_000;
    private final RestClient client;
    private final String apiKey;

    public RestSignatureClient(AiServiceProperties props, @Value("${app.signature.base-url:}") String baseUrl) {
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(props.connectTimeoutMs())).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofMillis(Math.max(60_000, props.readTimeoutMs())));
        this.client = RestClient.builder().baseUrl(baseUrl == null || baseUrl.isBlank() ? props.baseUrl() : baseUrl).requestFactory(factory).build();
        this.apiKey = props.apiKey();
    }

    @Override
    public String analyze(byte[] image, String chequeNumber, String accountNumber) {
        if (apiKey == null || apiKey.isBlank()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_SERVICE_NOT_CONFIGURED", "The signature service is not configured.");
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(image) {
            @Override
            public String getFilename() { return "cheque"; }
        });
        if (chequeNumber != null) body.add("chequeNumber", chequeNumber); // the reference lookup key
        if (accountNumber != null) body.add("accountNumber", accountNumber); // shown only; never a lookup key
        try {
            String json = client.post().uri("/ai/v1/signature/analyze").header("X-Internal-Api-Key", apiKey).contentType(MediaType.MULTIPART_FORM_DATA).body(body).retrieve().body(String.class);
            if (json == null || json.length() > MAX_RESPONSE_CHARS) throw new ApiException(HttpStatus.BAD_GATEWAY, "SIGNATURE_RESPONSE_INVALID", "The signature service returned an unusable response.");
            return json;
        } catch (HttpStatusCodeException e) {
            int s = e.getStatusCode().value();
            if (s == 422) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SIGNATURE_IMAGE_UNREADABLE", "The cheque image could not be read for signature analysis.");
            throw new ApiException(HttpStatus.BAD_GATEWAY, s == 503 ? "SIGNATURE_SERVICE_UNAVAILABLE" : "SIGNATURE_SERVICE_ERROR", "The signature service could not complete the analysis.");
        } catch (ResourceAccessException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "SIGNATURE_SERVICE_UNAVAILABLE", "The signature service is not reachable.");
        }
    }
}
