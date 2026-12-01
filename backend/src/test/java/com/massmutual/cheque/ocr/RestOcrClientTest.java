package com.massmutual.cheque.ocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.massmutual.cheque.config.AiServiceProperties;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Real HTTP against a local stub server: auth header, error mapping, timeout, connection refused. */
class RestOcrClientTest {

    private HttpServer server;
    private final AtomicReference<String> keySeen = new AtomicReference<>();
    private final AtomicReference<String> contentType = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String body = "{}";
    private volatile long delayMs = 0;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ai/v1/ocr/extract", ex -> {
            keySeen.set(ex.getRequestHeaders().getFirst("X-Internal-Api-Key"));
            contentType.set(ex.getRequestHeaders().getFirst("Content-Type"));
            ex.getRequestBody().readAllBytes();
            try { Thread.sleep(delayMs); } catch (InterruptedException ignored) { }
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            try {
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(status, b.length);
                ex.getResponseBody().write(b);
            } catch (java.io.IOException ignored) { // client already timed out
            } finally {
                ex.close();
            }
        });
        server.start();
    }

    @AfterEach
    void stop() { server.stop(0); }

    private RestOcrClient client(String key, int readMs) {
        return new RestOcrClient(new AiServiceProperties("http://127.0.0.1:" + server.getAddress().getPort(), key, 500, readMs, 300));
    }

    private void expectCode(RestOcrClient c, String code) {
        assertThatThrownBy(() -> c.extract(new byte[] {1, 2, 3})).isInstanceOf(OcrClientException.class).hasMessage(code);
    }

    @Test
    void sendsMultipartWithTheInternalKeyAndReturnsTheBody() {
        body = "{\"ok\":true}";
        assertThat(client("k-123", 2000).extract(new byte[] {1, 2, 3})).isEqualTo("{\"ok\":true}");
        assertThat(keySeen.get()).isEqualTo("k-123");
        assertThat(contentType.get()).startsWith("multipart/form-data");
    }

    @Test
    void refusesToCallWithoutAConfiguredKey() {
        expectCode(client("", 2000), "AI_SERVICE_NOT_CONFIGURED");
        assertThat(keySeen.get()).isNull();
    }

    @Test
    void mapsServiceFailures() {
        RestOcrClient c = client("k", 2000);
        status = 503; body = "{\"errorCode\":\"OCR_ENGINE_UNAVAILABLE\"}"; expectCode(c, "AI_SERVICE_UNAVAILABLE");
        status = 401; expectCode(c, "AI_SERVICE_AUTH_FAILED");
        status = 500; expectCode(c, "AI_SERVICE_ERROR");
        status = 504; expectCode(c, "AI_SERVICE_TIMEOUT");
        status = 422; body = "{\"errorCode\":\"UNREADABLE_FILE\"}"; expectCode(c, "AI_REJECTED_UNREADABLE_FILE");
        status = 413; body = "<html>"; expectCode(c, "AI_REJECTED_FILE");
    }

    @Test
    void timesOutWhenTheServiceIsSlow() {
        delayMs = 1500;
        expectCode(client("k", 300), "AI_SERVICE_TIMEOUT");
    }

    @Test
    void reportsUnavailableWhenNothingIsListening() {
        int port = server.getAddress().getPort();
        server.stop(0);
        RestOcrClient c = new RestOcrClient(new AiServiceProperties("http://127.0.0.1:" + port, "k", 500, 1000, 300));
        expectCode(c, "AI_SERVICE_UNAVAILABLE");
    }
}
