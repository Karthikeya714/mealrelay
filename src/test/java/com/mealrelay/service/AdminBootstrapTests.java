package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.config.DevAdminBootstrapRunner;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

class AdminBootstrapTests extends IntegrationTestBase {

    @Autowired
    private AdminBootstrapService bootstrapService;
    @Autowired
    private ApplicationContext context;

    @Test
    void createsAdminWithHashedPassword() {
        String email = uniqueEmail("boot");

        assertThat(bootstrapService.createAdminIfAbsent(email, PASSWORD)).isTrue();

        User admin = users.findByEmail(email).orElseThrow();
        assertThat(admin.getRole()).isEqualTo(Role.ADMIN);
        assertThat(admin.getPasswordHash()).isNotEqualTo(PASSWORD);
        assertThat(passwordEncoder.matches(PASSWORD, admin.getPasswordHash())).isTrue();
    }

    @Test
    void runningTwiceDoesNotCreateASecondOrOverwriteTheFirstAccount() {
        String email = uniqueEmail("boot");
        bootstrapService.createAdminIfAbsent(email, PASSWORD);
        String firstHash = users.findByEmail(email).orElseThrow().getPasswordHash();

        assertThat(bootstrapService.createAdminIfAbsent(email.toUpperCase(), "another-password-1")).isFalse();

        assertThat(users.findByEmail(email).orElseThrow().getPasswordHash()).isEqualTo(firstHash);
    }

    @Test
    void doesNotTurnAnExistingNonAdminIntoAnAdmin() {
        User donor = saveUser(Role.DONOR);

        assertThat(bootstrapService.createAdminIfAbsent(donor.getEmail(), PASSWORD)).isFalse();

        assertThat(users.findByEmail(donor.getEmail()).orElseThrow().getRole()).isEqualTo(Role.DONOR);
    }

    @Test
    void weakPasswordIsRefusedAndNothingIsCreated() {
        String email = uniqueEmail("boot");

        assertThatThrownBy(() -> bootstrapService.createAdminIfAbsent(email, "short"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("short");
        assertThat(users.existsByEmail(email)).isFalse();
    }

    @Test
    void devRunnerDoesNotExistOutsideTheDevProfile() {
        assertThat(context.getBeansOfType(DevAdminBootstrapRunner.class)).isEmpty();
    }
}
