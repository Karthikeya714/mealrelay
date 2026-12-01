package com.mealrelay.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.service.AdminBootstrapService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;

/** The production first-run rule: one administrator, chosen by the deployer, and never a second one by accident. */
class ProductionAdminBootstrapTests extends IntegrationTestBase {

    private static final String STRONG = "a-long-test-passphrase-1";

    @Autowired
    private AdminBootstrapService bootstrap;

    private ProductionAdminBootstrapRunner runner(String email, String password) {
        return new ProductionAdminBootstrapRunner(bootstrap, email, password);
    }

    @Test
    void createsTheFirstAdminOnlyWhileNoneExists() {
        assumeFalse(bootstrap.adminExists(), "the shared test database already holds an administrator");

        assertThat(bootstrap.createFirstAdminIfNone("First.Admin@Example.org", STRONG)).isTrue();

        User admin = users.findByEmail("first.admin@example.org").orElseThrow();
        assertThat(admin.getRole()).isEqualTo(Role.ADMIN);
        assertThat(admin.getPasswordHash()).isNotEqualTo(STRONG).startsWith("$2");
        assertThat(admin.isEmailVerified()).as("set by the deployer, so there is no mailbox to confirm").isTrue();
    }

    @Test
    void leavingTheVariablesSetCannotAddASecondAdmin() {
        bootstrap.createFirstAdminIfNone("owner@example.org", STRONG);

        assertThat(bootstrap.createFirstAdminIfNone("intruder@example.org", STRONG)).isFalse();

        assertThat(users.existsByEmail("intruder@example.org")).isFalse();
    }

    @Test
    void aWeakPasswordStopsTheStartWithoutRevealingIt() {
        assumeFalse(bootstrap.adminExists(), "the shared test database already holds an administrator");

        assertThatThrownBy(() -> bootstrap.createFirstAdminIfNone("weak@example.org", "short"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("short ");
        assertThat(users.existsByEmail("weak@example.org")).isFalse();
    }

    @Test
    void theRunnerNeedsBothVariablesOrNeither() {
        assertThatThrownBy(() -> runner("owner@example.org", "").run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("both");
        assertThatThrownBy(() -> runner("", STRONG).run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("both");
        assertThatCode(() -> runner("", "").run(new DefaultApplicationArguments())).doesNotThrowAnyException();
    }

    @Test
    void theRunnerCreatesTheAdminFromTheVariables() {
        assumeFalse(bootstrap.adminExists(), "the shared test database already holds an administrator");

        runner("deployer@example.org", STRONG).run(new DefaultApplicationArguments());

        assertThat(users.findByEmail("deployer@example.org")).isPresent();
    }

    @Test
    void theRunnerIsHarmlessOnTheNextStart() {
        runner("deployer@example.org", STRONG).run(new DefaultApplicationArguments());
        long before = users.count();

        assertThatCode(() -> runner("deployer@example.org", STRONG).run(new DefaultApplicationArguments()))
                .doesNotThrowAnyException();
        assertThatCode(() -> runner("other@example.org", STRONG).run(new DefaultApplicationArguments()))
                .doesNotThrowAnyException();

        assertThat(users.count()).isEqualTo(before);
    }
}
