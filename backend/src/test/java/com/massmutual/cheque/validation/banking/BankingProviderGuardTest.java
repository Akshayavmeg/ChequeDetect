package com.massmutual.cheque.validation.banking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.mock.env.MockEnvironment;

class BankingProviderGuardTest {

    private static void start(String provider, String... profiles) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profiles);
        new BankingProviderGuard(env, provider).check();
    }

    @Test
    void mockProviderIsRefusedOutsideDevAndTest() {
        assertThatThrownBy(() -> start("mock")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> start("mock", "prod")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void mockProviderIsAllowedInDevAndTest() {
        assertThatCode(() -> start("mock", "dev")).doesNotThrowAnyException();
        assertThatCode(() -> start("mock", "test")).doesNotThrowAnyException();
    }

    @Test
    void anyOtherProviderSettingStartsAnywhere() {
        assertThatCode(() -> start("none")).doesNotThrowAnyException();
        assertThatCode(() -> start("none", "prod")).doesNotThrowAnyException();
    }

    @Test
    void theMockBeanIsDeclaredDevTestOnlyAndOptIn() {
        Profile p = MockBankingDataProvider.class.getAnnotation(Profile.class);
        assertThat(p.value()).containsExactlyInAnyOrder("dev", "test");
        ConditionalOnProperty c = MockBankingDataProvider.class.getAnnotation(ConditionalOnProperty.class);
        assertThat(c.name()).containsExactly("app.banking.provider");
        assertThat(c.havingValue()).isEqualTo("mock");
    }
}
