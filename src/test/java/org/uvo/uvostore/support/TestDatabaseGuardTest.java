package org.uvo.uvostore.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.env.MockEnvironment;

class TestDatabaseGuardTest {

    private final TestDatabaseGuard guard = new TestDatabaseGuard();

    private void check(MockEnvironment environment) {
        guard.postProcessEnvironment(environment, null);
    }

    @Test
    void acceptsATestDatabase() {
        assertThatCode(() -> check(new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/uvostore_test?charSet=UTF8")))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsTheDevelopmentDatabase() {
        assertThatThrownBy(() -> check(new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/uvo-store-e?charSet=UTF8")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("uvo-store-e");
    }

    @Test
    void rejectsTheE2eDatabase() {
        assertThatThrownBy(() -> check(new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/uvostore_e2e")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsAMissingUrl() {
        assertThatThrownBy(() -> check(new MockEnvironment())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aSuffixInTheParametersDoesNotCount() {
        assertThatThrownBy(() -> check(new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/uvostore?app=x_test")))
                .isInstanceOf(IllegalStateException.class);
    }

    /** Proves spring.factories registers the guard: a bare application pointed at the dev database never starts. */
    @Test
    void aRealStartupAgainstTheDevelopmentDatabaseAborts() {
        SpringApplication application = new SpringApplication(Empty.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        assertThatThrownBy(() -> application.run(
                "--spring.datasource.url=jdbc:postgresql://localhost:5432/uvo-store-e?charSet=UTF8"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("*_test");
    }

    @Configuration(proxyBeanMethods = false)
    static class Empty {
    }

    @Test
    void extractsTheDatabaseName() {
        assertThat(TestDatabaseGuard.databaseName("jdbc:postgresql://h:1/a_test?x=1")).isEqualTo("a_test");
        assertThat(TestDatabaseGuard.databaseName("jdbc:postgresql://h:1/")).isNull();
        assertThat(TestDatabaseGuard.databaseName(null)).isNull();
    }
}
