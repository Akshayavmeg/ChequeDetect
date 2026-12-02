package com.massmutual.cheque.fraud;

import static org.assertj.core.api.Assertions.assertThat;

import com.massmutual.cheque.dto.FraudDtos;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;

/** Shipped configuration, scope and wording guarantees that are checked against the real files. */
class FraudConfigAndScopeTest {
    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();

    private static Properties yaml(String path) {
        YamlPropertiesFactoryBean y = new YamlPropertiesFactoryBean();
        y.setResources(new FileSystemResource(path));
        return y.getObject();
    }

    private static List<String> keys(Properties p) { return p.keySet().stream().map(String::valueOf).sorted().toList(); }

    @Test
    void everyModuleFlagShipsFalse_inTheDefaultDevAndTestConfigurations() {
        for (String file : List.of("src/main/resources/application.yml", "src/test/resources/application.yml")) {
            Properties p = yaml(file);
            for (FraudModule m : FraudModule.values()) {
                // main: TAMPERING / DUPLICATE / SIGNATURE were enabled on the owner's explicit instruction (2026-12-03); PATTERNS and ANOMALY must stay off. test: everything off.
                boolean enabledInMain = file.startsWith("src/main") && (m == FraudModule.TAMPERING || m == FraudModule.DUPLICATE || m == FraudModule.SIGNATURE);
                assertThat(p.getProperty("app.fraud.modules." + m.name())).as(file + " " + m).isEqualTo(enabledInMain ? "true" : "false");
            }
            assertThat(keys(p).stream().filter(k -> k.startsWith("app.fraud.modules.")).toList()).hasSize(5); // four M6 modules + the M7 ANOMALY flag
        }
        assertThat(keys(yaml("src/main/resources/application-dev.yml")).stream().filter(k -> k.contains("fraud")).toList()).as("the dev profile must not enable anything").isEmpty();
    }

    @Test
    void noComposeOrDockerfileEnablesAModule() throws IOException {
        for (String f : List.of("docker/docker-compose.yml", "backend/Dockerfile", "ai-service/Dockerfile")) {
            assertThat(Files.readString(ROOT.resolve(f)).toUpperCase()).as(f).doesNotContain("APP_FRAUD").doesNotContain("FRAUD_MODULES");
        }
    }

    @Test
    void imageIntegrityStrengthIsCappedAtWeakInTheShippedConfiguration() {
        assertThat(yaml("src/main/resources/application.yml").getProperty("app.fraud.tampering.max-strength")).isEqualTo("WEAK");
    }

    @Test
    void noFraudCodeOrTestTouchesIdrbtOrOtherChequeDataPaths() throws IOException {
        List<Path> roots = List.of(ROOT.resolve("backend/src/main/java/com/massmutual/cheque/fraud"), ROOT.resolve("backend/src/test/java/com/massmutual/cheque/fraud"),
                ROOT.resolve("ai-service/app/fraud_detection"), ROOT.resolve("ai-service/app/signature_analysis"));
        List<Path> files = new java.util.ArrayList<>();
        for (Path r : roots) try (Stream<Path> s = Files.walk(r)) { s.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".py")).forEach(files::add); }
        files.add(ROOT.resolve("ai-service/app/api/fraud.py"));
        files.add(ROOT.resolve("ai-service/tests/test_fraud.py"));
        assertThat(files).hasSizeGreaterThan(15);
        for (Path f : files) {
            if (f.getFileName().toString().equals("FraudConfigAndScopeTest.java")) continue; // this file names the forbidden strings
            // the separate signature-analysis service (extraction, cheque-number reference lookup, Siamese model) lives beside region.py and reads reference images by design; only the fraud locator stays under this scope rule
            String path = f.toString().replace('\\', '/');
            if (path.contains("ai-service/app/signature_analysis/") && !f.getFileName().toString().equals("region.py") && !f.getFileName().toString().equals("__init__.py")) continue;
            String text = Files.readString(f).toLowerCase();
            assertThat(text).as(f.getFileName().toString()).doesNotContain("idrbt").doesNotContain("ocr-poc").doesNotContain("datasets").doesNotContain(".tif").doesNotContain("imread(");
        }
    }

    @Test
    void theLegacyFraudTablesAreNeverReferencedByCode() throws IOException {
        try (Stream<Path> s = Files.walk(ROOT.resolve("backend/src/main/java"))) {
            for (Path p : s.filter(x -> x.toString().endsWith(".java")).toList()) {
                String t = Files.readString(p);
                assertThat(t).as(p.getFileName().toString()).doesNotContain("\"fraud_analyses\"").doesNotContain("\"risk_scores\"").doesNotContain("\"manual_reviews\"");
            }
        }
    }

    @Test
    void thereIsNoSignatureReferenceStorageOrNearDuplicateCapability() throws IOException {
        String migration = Files.readString(ROOT.resolve("database/migrations/V8__fraud_analysis.sql")).toLowerCase();
        assertThat(migration).doesNotContain("create table image_fingerprints").doesNotContain("create table signature_reference").doesNotContain("create table fraud_artifacts");
        try (Stream<Path> s = Files.walk(ROOT.resolve("backend/src/main/java/com/massmutual/cheque/fraud"))) {
            for (Path p : s.filter(x -> x.toString().endsWith(".java")).toList()) {
                String t = Files.readString(p).toLowerCase();
                assertThat(t).as(p.getFileName().toString()).doesNotContain("phash").doesNotContain("hamming").doesNotContain("signaturecompare").doesNotContain("referencesample");
            }
        }
    }

    @Test
    void apiShapesHaveNoProbabilityScoreVerdictOrDecisionFields() {
        for (Class<?> c : FraudDtos.class.getDeclaredClasses()) {
            for (RecordComponent rc : c.getRecordComponents()) {
                assertThat(rc.getName().toLowerCase()).as(c.getSimpleName() + "." + rc.getName())
                        .doesNotContain("probab", "score", "verdict", "decision", "approv", "reject", "accuracy", "confidence");
            }
        }
        assertThat(Arrays.stream(ReviewPriority.values()).map(Enum::name)).noneMatch(n -> n.contains("FRAUD") || n.contains("REJECT") || n.contains("APPROVE"));
        assertThat(Arrays.stream(Tier.values()).map(Enum::name)).containsExactly("VERIFIED_FINDING", "SUSPICIOUS_INDICATOR", "INCONCLUSIVE");
        assertThat(Arrays.stream(Strength.values()).map(Enum::name)).containsExactly("WEAK", "MODERATE", "STRONG");
    }
}
