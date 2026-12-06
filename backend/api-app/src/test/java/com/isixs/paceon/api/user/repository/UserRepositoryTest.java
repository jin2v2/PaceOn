package com.isixs.paceon.api.user.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@ActiveProfiles("test")
class UserRepositoryTest {
    private static final Instant NOW = Instant.parse("2026-09-18T00:00:00Z");

    @Autowired
    private UserRepository users;

    @Test
    void nicknameLookupUsesCaseInsensitiveTrimmedLowerComparison() {
        User runner = User.createGoogleUser("google-runner", NOW);
        runner.completeProfile("Runner", (short) 2000, new BigDecimal("165.0"),
                new BigDecimal("55.0"), true, NOW);
        users.saveAndFlush(runner);

        assertThat(users.existsByNicknameIgnoreCase("runner")).isTrue();
        assertThat(users.existsByNicknameIgnoreCase("RUNNER")).isTrue();
        assertThat(users.existsByNicknameIgnoreCase(" runner ")).isTrue();
        assertThat(users.existsByNicknameIgnoreCase("Different")).isFalse();
    }

    @Test
    void nicknameLookupExcludesCurrentUserUsingTrimmedLowerComparison() {
        User current = User.createGoogleUser("google-current", NOW);
        current.completeProfile("Runner", (short) 2000, new BigDecimal("165.0"),
                new BigDecimal("55.0"), true, NOW);
        users.saveAndFlush(current);

        assertThat(users.existsByNicknameIgnoreCaseExcludingUser("runner", current.getId())).isFalse();

        User other = User.createGoogleUser("google-other", NOW);
        other.completeProfile("Other", (short) 2000, new BigDecimal("165.0"),
                new BigDecimal("55.0"), true, NOW);
        users.saveAndFlush(other);

        assertThat(users.existsByNicknameIgnoreCaseExcludingUser("RUNNER", other.getId())).isTrue();
    }

    @Test
    void nicknameLookupStillIncludesInactiveUsers() {
        User inactive = User.createGoogleUser("google-inactive", NOW);
        inactive.completeProfile("Runner", (short) 2000, new BigDecimal("165.0"),
                new BigDecimal("55.0"), true, NOW);
        inactive.deactivate();
        users.saveAndFlush(inactive);

        User current = User.createGoogleUser("google-current-inactive-check", NOW);
        current.completeProfile("Current", (short) 2000, new BigDecimal("165.0"),
                new BigDecimal("55.0"), true, NOW);
        users.saveAndFlush(current);

        assertThat(users.existsByNicknameIgnoreCaseExcludingUser("runner", current.getId())).isTrue();
    }
}
