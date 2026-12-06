package com.isixs.paceon.api.auth.config;

import static com.isixs.paceon.api.AuthTestSupport.*;
import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AuthPropertiesTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(AuthConfiguration.class)
            .withPropertyValues("paceon.auth.jwt.secret-base64=" + KEY, "paceon.auth.jwt.access-ttl=30m",
                    "paceon.auth.refresh.ttl=14d", "paceon.auth.refresh.key-prefix=paceon:test:auth");

    @Test void startsWithoutGoogleProperties() {
        context.run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(AuthProperties.class).jwt().accessTtl().toMinutes()).isEqualTo(30);
            assertThat(result.getBean(AuthProperties.class).refresh().ttl().toDays()).isEqualTo(14);
            assertThat(result.getBean(AuthProperties.class).toString()).doesNotContain(KEY);
        });
    }

    @Test void invalidConfigurationFailsStartup() {
        for (String property : new String[]{
                "paceon.auth.jwt.secret-base64=not-base64!",
                "paceon.auth.jwt.secret-base64=YQ==",
                "paceon.auth.jwt.access-ttl=0s",
                "paceon.auth.jwt.access-ttl=-1s",
                "paceon.auth.refresh.ttl=0s",
                "paceon.auth.refresh.ttl=-1s",
                "paceon.auth.refresh.key-prefix="}) {
            context.withPropertyValues(property).run(result -> assertThat(result).hasFailed());
        }
    }
}
