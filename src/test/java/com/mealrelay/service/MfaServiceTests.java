package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.exception.AccountSecurityException;
import com.mealrelay.repository.RecoveryCodeStore;
import com.mealrelay.security.SecretBox;
import com.mealrelay.security.Totp;
import com.mealrelay.service.MfaService.Enrollment;
import com.mealrelay.service.MfaService.Result;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** Two-factor sign-in: enrolment, the second step, guessing limits, replay, recovery codes and turning it off. */
class MfaServiceTests extends NotificationTestBase {

    @Autowired
    private MfaService mfa;
    @Autowired
    private SecretBox secretBox;
    @Autowired
    private RecoveryCodeStore recoveryStore;
    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    private User user;

    @BeforeEach
    void aUser() {
        user = saveUser(Role.DONOR);
    }

    private String codeNow(String secret) {
        return Totp.code(secret, Totp.stepOf(clock.instant()));
    }

    /** Enrols the user and returns {secret, first recovery code}. */
    private String[] enrolled() {
        Enrollment enrollment = mfa.beginEnrollment(user.getId());
        List<String> recovery = mfa.confirmEnrollment(user.getId(), codeNow(enrollment.secret()));
        clock.advance(Duration.ofSeconds(31)); // the enrolment code's step is spent; the next code comes from the next step
        return new String[]{enrollment.secret(), recovery.get(0)};
    }

    private User fresh() {
        entityManager.flush();
        entityManager.clear();
        return users.findById(user.getId()).orElseThrow();
    }

    // ---------- turning it on ----------

    @Test
    void enrolmentStoresTheSecretEncryptedAndStaysOffUntilACodeIsConfirmed() {
        Enrollment enrollment = mfa.beginEnrollment(user.getId());

        User stored = fresh();
        assertThat(stored.isMfaEnabled()).isFalse();
        assertThat(stored.getMfaSecret()).startsWith("v1:").doesNotContain(enrollment.secret());
        assertThat(secretBox.decrypt(stored.getMfaSecret(), user.getId().toString())).isEqualTo(enrollment.secret());
        assertThat(enrollment.otpauthUri()).contains("secret=" + enrollment.secret()).contains(user.getEmail().replace("@", "%40"));
        assertThat(mfa.isEnabled(user.getId())).isFalse();
        // a second step is not asked for while it is off
        assertThat(mfa.verifyLogin(user.getId(), codeNow(enrollment.secret()))).isEqualTo(Result.WRONG);
    }

    @Test
    void aWrongFirstCodeDoesNotTurnItOnAndACorrectOneDoesAndGivesEightRecoveryCodes() {
        Enrollment enrollment = mfa.beginEnrollment(user.getId());

        assertThatThrownBy(() -> mfa.confirmEnrollment(user.getId(), "000000")).isInstanceOf(AccountSecurityException.class);
        assertThat(mfa.isEnabled(user.getId())).isFalse();

        List<String> codes = mfa.confirmEnrollment(user.getId(), codeNow(enrollment.secret()));

        assertThat(mfa.isEnabled(user.getId())).isTrue();
        assertThat(codes).hasSize(8).doesNotHaveDuplicates().allMatch(c -> c.matches("[a-z2-9]{5}-[a-z2-9]{5}"));
        assertThat(mfa.unusedRecoveryCodes(user.getId())).isEqualTo(8);
        // only hashes are stored
        List<String> stored = jdbc.queryForList("select code_hash from mfa_recovery_codes where user_id = :id", Map.of("id", user.getId()), String.class);
        assertThat(stored).hasSize(8).allMatch(h -> h.matches("[0-9a-f]{64}"));
        for (String code : codes) {
            assertThat(stored).doesNotContain(code).doesNotContain(code.replace("-", ""));
        }
        assertThatThrownBy(() -> mfa.beginEnrollment(user.getId())).as("already on").isInstanceOf(AccountSecurityException.class);
    }

    @Test
    void confirmingWithoutStartingIsRefused() {
        assertThatThrownBy(() -> mfa.confirmEnrollment(user.getId(), "123456")).isInstanceOf(AccountSecurityException.class);
    }

    // ---------- the second step ----------

    @Test
    void aCorrectCodeIsAcceptedOnceAndTheSameCodeCannotBeReplayed() {
        String secret = enrolled()[0];
        String code = codeNow(secret);

        assertThat(mfa.verifyLogin(user.getId(), code)).isEqualTo(Result.OK);
        assertThat(mfa.verifyLogin(user.getId(), code)).as("replay").isEqualTo(Result.WRONG);
        assertThat(mfa.verifyLogin(user.getId(), codeNow(secret))).as("same step, other tries").isEqualTo(Result.WRONG);

        clock.advance(Duration.ofSeconds(31));
        assertThat(mfa.verifyLogin(user.getId(), codeNow(secret))).as("next step").isEqualTo(Result.OK);
    }

    @Test
    void spacesAroundACodeAreIgnoredAndOtherTextIsWrong() {
        String secret = enrolled()[0];
        String code = codeNow(secret);

        assertThat(mfa.verifyLogin(user.getId(), "  " + code.substring(0, 3) + " " + code.substring(3) + " ")).isEqualTo(Result.OK);
        for (String bad : new String[]{null, "abc", "1234567", "'; drop table users; --"}) { // four: the fifth wrong code would lock
            assertThat(mfa.verifyLogin(user.getId(), bad)).as(String.valueOf(bad)).isEqualTo(Result.WRONG);
        }
    }

    @Test
    void aRecoveryCodeWorksOnceAndSpendingItIsAudited() {
        String recovery = enrolled()[1];

        assertThat(mfa.verifyLogin(user.getId(), recovery)).isEqualTo(Result.RECOVERY_CODE_USED);
        assertThat(mfa.verifyLogin(user.getId(), recovery)).as("used up").isEqualTo(Result.WRONG);
        assertThat(mfa.unusedRecoveryCodes(user.getId())).isEqualTo(7);
        assertThat(auditLogs.findAll().stream().anyMatch(a -> "MFA_RECOVERY_CODE_USED".equals(a.getAction()))).isTrue();
    }

    @Test
    void recoveryCodesAreTypedWithOrWithoutTheDashAndInAnyCase() {
        Enrollment enrollment = mfa.beginEnrollment(user.getId());
        List<String> codes = mfa.confirmEnrollment(user.getId(), codeNow(enrollment.secret()));

        assertThat(mfa.verifyLogin(user.getId(), codes.get(0).toUpperCase())).isEqualTo(Result.RECOVERY_CODE_USED);
        assertThat(mfa.verifyLogin(user.getId(), codes.get(1).replace("-", ""))).isEqualTo(Result.RECOVERY_CODE_USED);
        assertThat(mfa.verifyLogin(user.getId(), " " + codes.get(2) + " ")).isEqualTo(Result.RECOVERY_CODE_USED);
    }

    // ---------- guessing ----------

    @Test
    void afterFiveWrongCodesTheStepIsLockedEvenForTheRightCodeUntilTheLockEnds() {
        String secret = enrolled()[0];

        for (int i = 0; i < 4; i++) {
            assertThat(mfa.verifyLogin(user.getId(), "000000")).isEqualTo(Result.WRONG);
        }
        assertThat(mfa.verifyLogin(user.getId(), "000000")).as("the fifth").isEqualTo(Result.LOCKED);
        assertThat(mfa.verifyLogin(user.getId(), codeNow(secret))).as("right code while locked").isEqualTo(Result.LOCKED);
        assertThat(auditLogs.findAll().stream().filter(a -> "MFA_LOCKED".equals(a.getAction())).count()).isEqualTo(1);

        clock.advance(Duration.ofMinutes(14));
        assertThat(mfa.verifyLogin(user.getId(), codeNow(secret))).as("still locked").isEqualTo(Result.LOCKED);
        clock.advance(Duration.ofMinutes(2));
        assertThat(mfa.verifyLogin(user.getId(), codeNow(secret))).as("lock over").isEqualTo(Result.OK);
    }

    @Test
    void aSuccessResetsTheCountOfWrongCodes() {
        String secret = enrolled()[0];
        for (int i = 0; i < 4; i++) {
            mfa.verifyLogin(user.getId(), "000000");
        }
        assertThat(mfa.verifyLogin(user.getId(), codeNow(secret))).isEqualTo(Result.OK);
        clock.advance(Duration.ofSeconds(31));
        for (int i = 0; i < 4; i++) {
            assertThat(mfa.verifyLogin(user.getId(), "000000")).isEqualTo(Result.WRONG); // four more are still fine
        }
        assertThat(mfa.verifyLogin(user.getId(), codeNow(secret))).isEqualTo(Result.OK);
    }

    @Test
    void theCountOfWrongCodesSurvivesARefusedRequest() {
        enrolled();
        // refused requests throw, and the transaction must still keep the failed attempt
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> mfa.regenerateRecoveryCodes(user.getId(), "000000")).isInstanceOf(AccountSecurityException.class);
        }
        assertThat(fresh().getMfaFailedAttempts()).isEqualTo(4);
        assertThatThrownBy(() -> mfa.regenerateRecoveryCodes(user.getId(), "000000")).isInstanceOf(AccountSecurityException.class);
        assertThat(fresh().getMfaLockedUntil()).isNotNull();
    }

    // ---------- turning it off, new codes ----------

    @Test
    void turningItOffNeedsThePasswordAndACodeAndRemovesTheSecretAndTheRecoveryCodes() {
        String secret = enrolled()[0];

        assertThatThrownBy(() -> mfa.disable(user.getId(), "wrong password", codeNow(secret))).hasMessageContaining("password");
        assertThatThrownBy(() -> mfa.disable(user.getId(), PASSWORD, "000000")).isInstanceOf(AccountSecurityException.class);
        assertThat(mfa.isEnabled(user.getId())).isTrue();

        mfa.disable(user.getId(), PASSWORD, codeNow(secret));

        User stored = fresh();
        assertThat(stored.isMfaEnabled()).isFalse();
        assertThat(stored.getMfaSecret()).isNull();
        assertThat(mfa.unusedRecoveryCodes(user.getId())).isZero();
        assertThat(auditLogs.findAll().stream().anyMatch(a -> "MFA_DISABLED".equals(a.getAction()))).isTrue();
        assertThatThrownBy(() -> mfa.disable(user.getId(), PASSWORD, codeNow(secret))).as("already off").isInstanceOf(AccountSecurityException.class);
    }

    @Test
    void newRecoveryCodesReplaceTheOldOnesWhichStopWorking() {
        String[] first = enrolled();
        List<String> fresh = mfa.regenerateRecoveryCodes(user.getId(), codeNowNextStep(first[0]));

        assertThat(fresh).hasSize(8).doesNotContain(first[1]);
        assertThat(mfa.verifyLogin(user.getId(), first[1])).isEqualTo(Result.WRONG);
        assertThat(mfa.verifyLogin(user.getId(), fresh.get(0))).isEqualTo(Result.RECOVERY_CODE_USED);
    }

    private String codeNowNextStep(String secret) {
        clock.advance(Duration.ofSeconds(31));
        return codeNow(secret);
    }

    @Test
    void aSuspendedAccountAndAnUnknownAccountGetNothing() {
        String secret = enrolled()[0];
        User admin = saveUser(Role.ADMIN);
        user = users.findById(user.getId()).orElseThrow();
        user.suspend(admin, "test", clock.instant());
        users.saveAndFlush(user);

        assertThat(mfa.verifyLogin(user.getId(), codeNow(secret))).isEqualTo(Result.WRONG);
        assertThat(mfa.verifyLogin(999_999_999L, "123456")).isEqualTo(Result.WRONG);
    }

    @Test
    void aSecretCopiedToAnotherUsersRowIsUseless() {
        Enrollment enrollment = mfa.beginEnrollment(user.getId());
        User other = saveUser(Role.DONOR);
        jdbc.update("update users set mfa_secret = (select mfa_secret from users where id = :from), mfa_enabled = true where id = :to",
                Map.of("from", user.getId(), "to", other.getId()));
        entityManager.clear();

        assertThatThrownBy(() -> mfa.verifyLogin(other.getId(), codeNow(enrollment.secret()))).isInstanceOf(IllegalStateException.class);
    }
}
