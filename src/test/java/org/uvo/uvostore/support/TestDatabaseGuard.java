package org.uvo.uvostore.support;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * F0: no Spring context started from the test classpath may point at a database whose name does
 * not end in {@code _test}.
 *
 * <p>The suite used to inherit {@code DB_URL} from {@code application.properties}, and several
 * tests commit and purge for real ({@code CommittedFixtures}, {@code purgeStore}, the
 * {@code *InterruptionTest}s). {@code src/test/resources/config/application.properties} now points
 * at {@code uvostore_test}; this class is what still fails when someone overrides the URL from the
 * command line or the environment ({@code SPRING_DATASOURCE_URL}, {@code TEST_DB_URL}).</p>
 *
 * <p>It lives under {@code src/test}, so the application never loads it. Registered in
 * {@code src/test/resources/META-INF/spring.factories}. The E2E launcher has its own rule (names
 * must end in {@code _e2e}) and doesn't go through here.</p>
 */
public class TestDatabaseGuard implements EnvironmentPostProcessor, Ordered {

    static final String SUFFIX = "_test";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String url = environment.getProperty("spring.datasource.url");
        String database = databaseName(url);
        if (database != null && database.endsWith(SUFFIX)) {
            return;
        }
        throw new IllegalStateException("""
                The test suite only runs against a *%s database, and this context points at: %s
                  src/test/resources/config/application.properties sets uvostore_test; something overrode it."""
                .formatted(SUFFIX, url == null ? "(no spring.datasource.url)" : url));
    }

    /** {@code jdbc:postgresql://host:5432/uvostore_test?charSet=UTF8} → {@code uvostore_test}. */
    static String databaseName(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String withoutParameters = url.split("[?;]", 2)[0];
        int slash = withoutParameters.lastIndexOf('/');
        if (slash < 0 || slash == withoutParameters.length() - 1) {
            return null;
        }
        return withoutParameters.substring(slash + 1);
    }

    /** After the config data and profiles are loaded, so it sees the final URL. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
