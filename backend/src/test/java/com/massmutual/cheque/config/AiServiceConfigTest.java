package com.massmutual.cheque.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.FileSystemResource; // main yml (a test application.yml shadows it on the classpath)

/** app.ai.* binds from application.yml: AI_SERVICE_URL / INTERNAL_API_KEY override it (host-run preview uses a loopback relay). */
class AiServiceConfigTest {

    private AiServiceProperties bind(Map<String, Object> env) throws Exception {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new MapPropertySource("env", env));
        for (var ps : new YamlPropertySourceLoader().load("yml", new FileSystemResource("src/main/resources/application.yml"))) sources.addLast(ps);
        // yml placeholders like ${AI_SERVICE_URL:default} need the env source to resolve
        var resolver = new org.springframework.core.env.PropertySourcesPropertyResolver(sources);
        Map<String, Object> resolved = new java.util.HashMap<>();
        for (String k : List.of("app.ai.base-url", "app.ai.api-key", "app.ai.connect-timeout-ms"))
            resolved.put(k, resolver.getProperty(k));
        return new Binder(ConfigurationPropertySources.from(new MapPropertySource("r", resolved)))
                .bind("app.ai", AiServiceProperties.class).get();
    }

    @Test
    void defaultsToLocalhostWhenNothingIsConfigured() throws Exception {
        AiServiceProperties p = bind(Map.of());
        assertThat(p.baseUrl()).isEqualTo("http://localhost:8000");
        assertThat(p.apiKey()).isEmpty(); // RestOcrClient then refuses with AI_SERVICE_NOT_CONFIGURED
    }

    @Test
    void environmentOverridesUrlAndKey() throws Exception {
        AiServiceProperties p = bind(Map.of("AI_SERVICE_URL", "http://127.0.0.1:18000", "INTERNAL_API_KEY", "k"));
        assertThat(p.baseUrl()).isEqualTo("http://127.0.0.1:18000");
        assertThat(p.apiKey()).isEqualTo("k");
        assertThat(p.connectTimeoutMs()).isEqualTo(3000);
    }
}
