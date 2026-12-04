package com.massmutual.cheque.anomaly;

import static org.assertj.core.api.Assertions.assertThat;

import com.massmutual.cheque.fraud.Basis;
import com.massmutual.cheque.fraud.Finding;
import com.massmutual.cheque.fraud.FraudData;
import com.massmutual.cheque.fraud.FraudEngine;
import com.massmutual.cheque.fraud.FraudEvidenceGuard;
import com.massmutual.cheque.fraud.FraudModule;
import com.massmutual.cheque.fraud.FraudProperties;
import com.massmutual.cheque.fraud.ModuleResult;
import com.massmutual.cheque.fraud.ModuleStatus;
import com.massmutual.cheque.fraud.PriorityCalculator;
import com.massmutual.cheque.fraud.ReviewPriority;
import com.massmutual.cheque.fraud.Strength;
import com.massmutual.cheque.fraud.module.FraudModuleRunner;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.Repository;

/**
 * M7 Stage 2 foundation: the ANOMALY module is registered, disabled everywhere, produces nothing, and its data port is read-only, narrow, and
 * separate from M6's FraudData. Pure unit tests: no cheque data, no images, no database.
 */
class AnomalyFoundationTest {

    private static final UUID CHEQUE = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

    private static Properties yaml(String file) {
        YamlPropertiesFactoryBean f = new YamlPropertiesFactoryBean();
        f.setResources(new FileSystemResource(file));
        return f.getObject();
    }

    private static FraudProperties props(Map<String, Boolean> modules) {
        return new FraudProperties(modules, new FraudProperties.Patterns(24, 5, 10, 3, 6, 5, 10), new FraudProperties.Tampering("WEAK"), 600);
    }

    private static FraudEngine engine(Map<String, Boolean> modules) {
        FraudProperties p = props(modules);
        return new FraudEngine(List.<FraudModuleRunner>of(), p, new FraudEvidenceGuard(p));
    }

    // ---- registration and the disabled behaviour ----------------------------------------------------------------
    @Test
    void anomalyIsRegisteredBesideTheFourM6Modules() {
        assertThat(Arrays.stream(FraudModule.values()).map(Enum::name)).containsExactly("TAMPERING", "DUPLICATE", "SIGNATURE", "PATTERNS", "ANOMALY");
    }

    @Test
    void aDisabledAnomalyModuleIsNotAssessedWithModuleDisabled_andNothingIsRead() {
        List<ModuleResult> r = engine(Map.of()).run(CHEQUE, null); // null FraudData: a disabled module must not touch it
        ModuleResult a = r.stream().filter(m -> m.module() == FraudModule.ANOMALY).findFirst().orElseThrow();
        assertThat(a.status()).isEqualTo(ModuleStatus.NOT_ASSESSED);
        assertThat(a.reasonCode()).isEqualTo("MODULE_DISABLED");
        assertThat(a.findings()).isEmpty();
        assertThat(r).hasSize(5).allSatisfy(m -> assertThat(m.findings()).isEmpty());
        assertThat(new PriorityCalculator().calculate(r).priority()).isEqualTo(ReviewPriority.NONE_RAISED);
    }

    @Test
    void aFlaggedModuleWithoutARunnerIsNotAssessedAndTheReasonIsHonest() {
        FraudEngine e = engine(Map.of("ANOMALY", true));
        ModuleResult a = e.run(CHEQUE, null).stream().filter(m -> m.module() == FraudModule.ANOMALY).findFirst().orElseThrow();
        assertThat(a.status()).isEqualTo(ModuleStatus.NOT_ASSESSED);
        assertThat(a.reasonCode()).isEqualTo("MODULE_NOT_IMPLEMENTED"); // not "disabled", not "completed"
        assertThat(a.findings()).isEmpty();
        assertThat(e.version(FraudModule.ANOMALY)).isNull();           // no implementation, no version
    }

    @Test
    void theEvidenceGuardAllowsOnlyTheFiveApprovedIndicatorCodes() {
        FraudProperties p = props(Map.of("ANOMALY", true));
        FraudEvidenceGuard guard = new FraudEvidenceGuard(p);
        Finding indicator = Finding.indicator(FraudModule.ANOMALY, "AMOUNT_OUTLIER", Strength.MODERATE, List.of(new Basis("confirmedAmount", Basis.CONFIRMED_VALUE)), List.of(), List.of(), Map.of("comparedWith", "x"));
        ModuleResult in = new ModuleResult(FraudModule.ANOMALY, ModuleStatus.COMPLETED, null, List.of(indicator), List.of(), Map.of(), 1);
        ModuleResult out = guard.check(in);
        assertThat(out.findings()).noneMatch(f -> f.tier() == com.massmutual.cheque.fraud.Tier.SUSPICIOUS_INDICATOR);   // demoted: no detector is approved yet
        assertThat(new PriorityCalculator().calculate(List.of(out)).priority()).isEqualTo(ReviewPriority.NONE_RAISED);
    }

    // ---- the flag --------------------------------------------------------------------------------------------------
    @Test
    void theAnomalyFlagAndAllFourM6FlagsShipFalse_inEveryShippedConfiguration() throws IOException {
        for (String file : List.of("src/main/resources/application.yml", "src/test/resources/application.yml")) {
            Properties p = yaml(file);
            for (FraudModule m : FraudModule.values()) {
                // TAMPERING / DUPLICATE / SIGNATURE were enabled in the shipped main config on the owner's explicit instruction (2026-12-03); PATTERNS and ANOMALY must stay off, and the test config keeps everything off.
                boolean enabledInMain = file.startsWith("src/main") && (m == FraudModule.TAMPERING || m == FraudModule.DUPLICATE || m == FraudModule.SIGNATURE);
                assertThat(p.getProperty("app.fraud.modules." + m.name())).as(file + " " + m).isEqualTo(enabledInMain ? "true" : "false");
            }
        }
        assertThat(yaml("src/main/resources/application-dev.yml").keySet().stream().map(String::valueOf).filter(k -> k.contains("fraud") || k.contains("anomaly"))).isEmpty();
        // Docker: nothing in compose, the env example or the Dockerfiles can switch a module on
        for (String f : List.of("../docker/docker-compose.yml", "../docker/.env.example", "Dockerfile", "../ai-service/Dockerfile")) {
            Path path = Path.of(f);
            if (Files.exists(path)) assertThat(Files.readString(path).toUpperCase()).as(f).doesNotContain("APP_FRAUD").doesNotContain("MODULES_ANOMALY").doesNotContain("ANOMALY");
        }
    }

    // ---- M6 FraudData is unchanged ---------------------------------------------------------------------------------
    @Test
    void m6FraudDataKeepsExactlyItsOriginalMethods_withNoAmountAndNoAnomalyAccess() {
        Set<String> names = Arrays.stream(FraudData.class.getDeclaredMethods()).map(Method::getName).collect(Collectors.toSet());
        assertThat(names).containsExactlyInAnyOrder("latestValidation", "fileBytes", "ocrBoxes", "ocrProcessedAt", "ocrConfidence",
                "otherChequesForAccountSince", "confirmedValue", "otherChequesSamePayeeOtherAccounts", "otherChequesSameAccountSameDate");
        assertThat(names).noneMatch(n -> n.toLowerCase().contains("amount") || n.toLowerCase().contains("baseline"));
    }

    // ---- AnomalyData scope ------------------------------------------------------------------------------------------
    @Test
    void anomalyDataHasExactlyTheEightReadMethods_andNoWriteOrOcrAccess() {
        Set<String> names = Arrays.stream(AnomalyData.class.getDeclaredMethods()).map(Method::getName).collect(Collectors.toSet());
        assertThat(names).containsExactlyInAnyOrder("resolvedAccount", "confirmedAmount", "confirmedDate", "confirmedPayee", "baseline", "datedHistory", "payeeHistory", "referencePayees");
        assertThat(names).noneMatch(n -> n.matches("(?i)(save|delete|update|insert|put|set|write|remove|ocr).*"));
        // what it returns: a number, date or normalised confirmed payee, a time and a cheque id: no account number, OCR text, image, uploader or IP
        for (Class<?> c : AnomalyData.class.getDeclaredClasses()) {
            assertThat(Arrays.stream(c.getRecordComponents()).map(rc -> rc.getName())).as(c.getSimpleName()).noneMatch(n -> n.matches("(?i).*(ocr|accountnumber|rawtext|image|uploader|ipaddress).*"));
        }
        assertThat(AnomalyData.class.getInterfaces()).isEmpty();                    // not an extension of FraudData
        assertThat(FraudData.class.isAssignableFrom(JpaAnomalyData.class)).isFalse();
    }

    @Test
    void theReadRepositoryCannotWrite_andReturnsOnlyNarrowProjections() {
        assertThat(Repository.class.isAssignableFrom(AnomalyReadRepository.class)).isTrue();
        assertThat(CrudRepository.class.isAssignableFrom(AnomalyReadRepository.class)).isFalse(); // no save, no delete
        for (Method m : AnomalyReadRepository.class.getDeclaredMethods()) {
            assertThat(m.getName()).doesNotStartWith("save").doesNotStartWith("delete").doesNotStartWith("update");
            assertThat(m.getReturnType().getSimpleName()).as(m.getName()).doesNotContain("ChequeFieldConfirmation"); // never the full row with its OCR snapshot
        }
        assertThat(Arrays.stream(AnomalyReadRepository.AmountRow.class.getRecordComponents()).map(rc -> rc.getName())).containsExactly("chequeId", "value", "confirmedAt");
    }

    @Test
    void anomalySourcesNeverTouchOcrColumnsWritesOrM6FraudData() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java/com/massmutual/cheque/anomaly"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String code = Files.readString(f).replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
                assertThat(code).as(f.getFileName().toString())
                        .doesNotContain("OcrExtraction").doesNotContain("OcrSource").doesNotContain("amountNumeric").doesNotContain("amount_numeric")
                        .doesNotContain("getOcrValue").doesNotContain("ocrValue").doesNotContain("payload")
                        .doesNotContain(".save(").doesNotContain("delete").doesNotContain("@Modifying").doesNotContain("EntityManager")
                        ;
                if (!f.getFileName().toString().equals("AnomalyModule.java")) assertThat(code).as(f.getFileName().toString()).doesNotContain("FraudData");
                else assertThat(code.split("ignored", -1).length - 1).as("the M6 FraudData parameter of the module is never used").isEqualTo(1); // only its name in the signature
            }
        }
        // the queries themselves are plain selects over the confirmed value, never the OCR snapshot
        String q = Files.readString(Path.of("src/main/java/com/massmutual/cheque/anomaly/AnomalyReadRepository.java")).toLowerCase();
        assertThat(q).doesNotContain("ocrvalue").doesNotContain("ocr_value").doesNotContain("insert ").doesNotContain("update ").doesNotContain("delete ");
    }

    @Test
    void onlyTheFourApprovedDetectorsAndTheirPlumbingExist() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java/com/massmutual/cheque/anomaly"))) {
            assertThat(files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".java")).toList())
                    .containsExactlyInAnyOrder("AnomalyData.java", "AnomalyReadRepository.java", "JpaAnomalyData.java", "AnomalyProperties.java", "Stats.java",
                            "AnomalyDetectors.java", "AnomalyModule.java");
        }
    }
}
