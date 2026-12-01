package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.io.FileSystemResource;

/**
 * Loads the REAL shipped configuration files (src/main/resources, not the test copy) and proves every policy-confirmed flag is
 * false, so criticalFailure can never be true in a default or dev run. Test overrides live only under src/test.
 */
class ShippedConfigurationTest {

    private static Properties load(String file) {
        YamlPropertiesFactoryBean y = new YamlPropertiesFactoryBean();
        y.setResources(new FileSystemResource("src/main/resources/" + file));
        return y.getObject();
    }

    /** Keys of the loaded YAML (stringPropertyNames() is empty for Spring's adapting Properties). */
    private static java.util.List<String> keys(Properties p) {
        return p.keySet().stream().map(String::valueOf).sorted().toList();
    }

    @Test
    void everyPolicyConfirmedFlagShipsFalse_inTheDefaultAndDevConfigurations() {
        Properties main = load("application.yml");
        for (String rule : List.of("CHEQUE_DATE", "CHEQUE_SERIES", "ACCOUNT_STATUS", "DUPLICATE")) {
            assertThat(main.getProperty("app.validation.policy-confirmed." + rule)).as(rule).isEqualTo("false");
        }
        assertThat(keys(main).stream().filter(k -> k.startsWith("app.validation.policy-confirmed.")).toList()).hasSize(4);
        Properties dev = load("application-dev.yml");
        assertThat(keys(dev).stream().filter(k -> k.contains("policy-confirmed")).toList()).as("dev must not override the flags").isEmpty();
    }

    @Test
    void theTestCopyOfTheConfigurationAlsoKeepsThemFalse() {
        Properties test = load("../../test/resources/application.yml");
        var flags = keys(test).stream().filter(k -> k.startsWith("app.validation.policy-confirmed.")).toList();
        assertThat(flags).hasSize(4);
        flags.forEach(k -> assertThat(test.getProperty(k)).as(k).isEqualTo("false"));
    }

    @Test
    void theDatePolicyIsAnExplicitDevelopmentAssumption() throws Exception {
        String yml = Files.readString(Path.of("src/main/resources/application.yml"));
        assertThat(yml).contains("DEVELOPMENT ASSUMPTION");
        assertThat(yml).contains("ALL MUST SHIP AS false");
    }

    @Test
    void mockBankingIsOnlyEnabledByTheDevProfile() {
        assertThat(load("application.yml").getProperty("app.banking.provider")).isEqualTo("${BANKING_PROVIDER:none}");
        assertThat(load("application-dev.yml").getProperty("app.banking.provider")).isEqualTo("mock");
    }

    @Test
    void aFullyViolatedRunUnderTheShippedConfigurationHasNoCriticalFailure() {
        Properties main = load("application.yml");
        Map<String, Object> m = new java.util.HashMap<>();
        keys(main).stream().filter(k -> k.startsWith("app.validation.")).forEach(k -> m.put(k, main.getProperty(k)));
        assertThat(m).as("shipped validation properties were read").isNotEmpty();
        ValidationProperties shipped = new Binder(new MapConfigurationPropertySource(m)).bind("app.validation", ValidationProperties.class).get();
        for (RuleId id : RuleId.values()) assertThat(shipped.confirmed(id)).as(id.name()).isFalse();

        Fx.Case c = new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_CLOSED).confirm(ConfirmField.CHEQUE_DATE, "2026-01-01")
                .correct(ConfirmField.PAYEE_NAME, "Zed Quark").correct(ConfirmField.EXPECTED_PAYEE, "Rahul Sharma")
                .ocr(Fx.goodOcr().bank("ICICI BANK").ifsc("ICIC0MOCK01", 0.98));
        c.dups.refMatches.add(new DuplicateLookup.RunMatch(java.util.UUID.randomUUID(), true));
        c.props = shipped;
        c.provider.source = "STUB"; // even with a non-mock source
        List<RuleResult> results = Fx.engine().evaluate(c.ctx());
        assertThat(results).allSatisfy(r -> assertThat(r.outcome()).isEqualTo(Outcome.FAIL)); // ordinary FAILs are not suppressed
        assertThat(results).allSatisfy(r -> assertThat(r.severity()).isEqualTo(Severity.WARNING));
        assertThat(RunSummary.of(results).criticalFailure()).isFalse();
        assertThat(shipped.datePolicy().validityMonths()).isEqualTo(3); // the assumption is configuration
    }
}
