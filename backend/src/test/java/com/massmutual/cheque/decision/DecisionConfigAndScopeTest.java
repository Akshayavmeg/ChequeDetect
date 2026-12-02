package com.massmutual.cheque.decision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.massmutual.cheque.dto.DecisionDtos;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;

/** Shipped configuration and scope guarantees, checked against the real files. */
class DecisionConfigAndScopeTest {
    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();

    private static Properties yaml(String path) {
        YamlPropertiesFactoryBean y = new YamlPropertiesFactoryBean();
        y.setResources(new FileSystemResource(path));
        return y.getObject();
    }

    @Test
    void theShippedConfigurationDisablesTheEngineAndConfirmsNoPolicy() {
        Properties p = yaml("src/main/resources/application.yml");
        assertThat(p.getProperty("app.decision.enabled")).isEqualTo("false");
        assertThat(p.getProperty("app.decision.approval-policy-confirmed")).isEqualTo("false");
        assertThat(p.stringPropertyNames().stream().filter(k -> k.startsWith("app.decision.critical-rule-mapping")).toList()).isEmpty();
        assertThat(p.getProperty("app.decision.required-fraud-modules[0]")).isNull();
        assertThat(yaml("src/main/resources/application-dev.yml").stringPropertyNames().stream().filter(k -> k.contains("decision")).toList()).as("dev profile enables nothing").isEmpty();
    }

    @Test
    void noDeploymentFileEnablesTheEngine() throws IOException {
        for (String f : List.of("docker/docker-compose.yml", "backend/Dockerfile")) assertThat(Files.readString(ROOT.resolve(f)).toUpperCase()).as(f).doesNotContain("APP_DECISION").doesNotContain("DECISION_ENABLED");
    }

    @Test
    void b3AttemptingToConfigureARejectionIsRefusedAtStartup() {
        for (String bad : List.of("REJECT", "APPROVE", "reject")) assertThatThrownBy(() -> new DecisionProperties(true, null, false, Map.of("ACCOUNT_STATUS", bad), null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new DecisionProperties(true, null, false, Map.of("DUPLICATE", "MANUAL_REVIEW"), null, null).enabled()).isTrue();   // the only accepted value
    }

    @Test
    void theApprovedB1ToB5DefaultsAreWhatShips() {
        DecisionProperties d = new DecisionProperties(false, null, false, null, null, null);
        assertThat(d.enabled()).isFalse();                                                                                              // M8 stays disabled
        assertThat(d.policy().requiredConfirmations()).containsExactlyInAnyOrder("ACCOUNT_NUMBER", "PAYEE_NAME", "CHEQUE_DATE", "AMOUNT"); // B-4: all four confirmations
        assertThat(d.policy().requiredFraudModules()).as("B-4: a completed fraud module is not mandatory").isEmpty();
        assertThat(d.policyVersion()).isEqualTo("m8.policy.b1-b5-defaults");
        Properties p = yaml("src/main/resources/application.yml");
        assertThat(p.getProperty("app.decision.policy-version")).isEqualTo("m8.policy.b1-b5-defaults");
        assertThat(p.getProperty("app.decision.required-confirmations[0]")).isEqualTo("ACCOUNT_NUMBER");
        assertThat(p.getProperty("app.decision.required-confirmations[3]")).isEqualTo("AMOUNT");
        assertThat(p.getProperty("app.decision.required-fraud-modules[0]")).isNull();
        for (String module : List.of("TAMPERING", "DUPLICATE", "SIGNATURE", "PATTERNS", "ANOMALY")) assertThat(p.getProperty("app.fraud.modules." + module)).as("no unapproved module is enabled: " + module).isEqualTo(List.of("TAMPERING", "DUPLICATE", "SIGNATURE").contains(module) ? "true" : "false"); // those three were enabled on the owner's explicit instruction (2026-12-03); PATTERNS and ANOMALY stay off
        for (String rule : List.of("CHEQUE_DATE", "CHEQUE_SERIES", "ACCOUNT_STATUS", "DUPLICATE")) assertThat(p.getProperty("app.validation.policy-confirmed." + rule)).as(rule).isEqualTo("false");
    }

    @Test
    void b2TheDecisionCodeAndPanelNeverCallAChequeGenuineOrVerified() throws IOException {
        List<Path> files = new java.util.ArrayList<>();
        try (Stream<Path> s = Files.walk(ROOT.resolve("backend/src/main/java/com/massmutual/cheque/decision"))) { s.filter(x -> x.toString().endsWith(".java")).forEach(files::add); }
        files.add(ROOT.resolve("backend/src/main/java/com/massmutual/cheque/dto/DecisionDtos.java"));
        files.add(ROOT.resolve("frontend/src/components/DecisionPanel.tsx"));
        for (Path f : files) {
            String t = Files.readString(f).toLowerCase();
            assertThat(java.util.regex.Pattern.compile("\b(genuine|authentic|authenticity|legitimate cheque|is safe)\b").matcher(t).find()).as(f.getFileName().toString()).isFalse();   // whole words: "authenticated" is fine
        }
        assertThat(Files.readString(ROOT.resolve("frontend/src/components/DecisionPanel.tsx"))).contains("No concern identified under the configured checks");
    }

    @Test
    void b1TheDecisionCodeCannotChangeAChequeOrTakeAnyAction() throws IOException {
        try (Stream<Path> s = Files.walk(ROOT.resolve("backend/src/main/java/com/massmutual/cheque/decision"))) {
            for (Path p : s.filter(x -> x.toString().endsWith(".java")).toList()) {
                String t = Files.readString(p);
                assertThat(t).as(p.getFileName().toString()).doesNotContain("ChequeRepository").doesNotContain("setStatus").doesNotContain("claimForOcr").doesNotContain("finishOcr")
                        .doesNotContain("RestClient").doesNotContain("HttpClient").doesNotContain("FraudAiClient");
            }
        }
    }

    @Test
    void b3NoCodeInTheDecisionPackageCanProduceARejectionRecommendation() throws IOException {
        try (Stream<Path> s = Files.walk(ROOT.resolve("backend/src/main/java/com/massmutual/cheque/decision"))) {
            for (Path p : s.filter(x -> x.toString().endsWith(".java")).toList()) {
                if (p.getFileName().toString().equals("DecisionModel.java")) continue;   // the enum value itself is declared there
                assertThat(Files.readString(p)).as(p.getFileName().toString()).doesNotContain("Recommendation.REJECT").doesNotContain("FORCES_REJECT");
            }
        }
    }

    @Test
    void theApiShapesAndModelHaveNoScoreProbabilityWeightOrConfidenceFields() {
        List<Class<?>> types = new java.util.ArrayList<>(List.of(DecisionDtos.class.getDeclaredClasses()));
        types.addAll(List.of(DecisionModel.class.getDeclaredClasses()));
        for (Class<?> c : types) {
            if (!c.isRecord()) continue;
            for (RecordComponent rc : c.getRecordComponents()) {
                assertThat(rc.getName().toLowerCase()).as(c.getSimpleName() + "." + rc.getName()).doesNotContain("probab", "score", "weight", "confidence", "likelihood", "risklevel");
                assertThat(rc.getType()).as(c.getSimpleName() + "." + rc.getName()).isNotIn(double.class, float.class, Double.class, Float.class, java.math.BigDecimal.class);
            }
        }
    }

    @Test
    void theVocabularyIsTheDesignedOne() {
        assertThat(java.util.Arrays.stream(DecisionModel.Recommendation.values()).map(Enum::name)).containsExactly("APPROVE", "MANUAL_REVIEW", "REJECT");
        assertThat(java.util.Arrays.stream(DecisionModel.RiskCategory.values()).map(Enum::name)).containsExactly("BLOCKED", "HIGH_CONCERN", "ELEVATED_CONCERN", "NOT_ASSESSABLE", "NO_CONCERN_IDENTIFIED");
    }

    @Test
    void theDecisionCodeNeverReadsOcrConfidenceStartsAnalysesOrTouchesLegacyTablesOrIdrbt() throws IOException {
        Path dir = ROOT.resolve("backend/src/main/java/com/massmutual/cheque/decision");
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.filter(x -> x.toString().endsWith(".java")).toList()) {
                String t = Files.readString(p);
                String low = t.toLowerCase();
                assertThat(low).as(p.getFileName().toString()).doesNotContain("ocrconfidence").doesNotContain("getocrconfidence").doesNotContain("idrbt").doesNotContain("ocr-poc").doesNotContain("datasets");
                assertThat(t).as(p.getFileName().toString()).doesNotContain("\"risk_scores\"").doesNotContain("\"manual_reviews\"").doesNotContain("RiskScore")
                        .doesNotContain("ValidationService").doesNotContain("FraudAnalysisService").doesNotContain("ConfirmationService").doesNotContain(".start(");
            }
        }
    }

    @Test
    void theMigrationIsAdditiveAndNeverTouchesTheLegacyOrUpstreamTables() throws IOException {
        String sql = Files.readString(ROOT.resolve("database/migrations/V11__decision_runs.sql")).toLowerCase();
        String code = sql.replaceAll("--.*", "");
        assertThat(code).contains("create table decision_runs").doesNotContain("create table risk_scores").doesNotContain("create table manual_reviews").doesNotContain("score").doesNotContain("probab");
        // only statements that create the new table and its index: no ALTER/DROP/UPDATE/DELETE/INSERT statements ("ON DELETE" inside a foreign key is fine)
        assertThat(code.lines().map(String::strip).filter(l -> l.matches("(?i)^(alter|drop|update|delete|insert|truncate)\b.*"))).isEmpty();
    }
}
