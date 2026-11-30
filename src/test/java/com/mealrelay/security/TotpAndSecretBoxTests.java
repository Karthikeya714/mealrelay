package com.mealrelay.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.config.AccountSecurityProperties;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** The authenticator-code maths (checked against the published RFC 6238 test values) and the secret encryption. */
class TotpAndSecretBoxTests {

    /** The RFC 6238 test secret, the ASCII text "12345678901234567890", as Base32. */
    private static final String RFC_SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    private static AccountSecurityProperties withKey(String key) {
        return new AccountSecurityProperties(24, 30, 60, 5, 15, 10, key, "MealRelay");
    }

    private static String newKey() {
        byte[] bytes = new byte[32];
        new java.security.SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    // ---------- TOTP ----------

    @Test
    void matchesTheRfc6238TestValues() {
        // the RFC lists 8-digit codes; the 6-digit code is their last six digits
        assertThat(Totp.code(RFC_SECRET, 59 / 30)).isEqualTo("287082");
        assertThat(Totp.code(RFC_SECRET, 1111111109L / 30)).isEqualTo("081804");
        assertThat(Totp.code(RFC_SECRET, 1111111111L / 30)).isEqualTo("050471");
        assertThat(Totp.code(RFC_SECRET, 1234567890L / 30)).isEqualTo("005924");
        assertThat(Totp.code(RFC_SECRET, 2000000000L / 30)).isEqualTo("279037");
    }

    @Test
    void base32RoundTripsAndNewSecretsAreRandomAndWellFormed() {
        byte[] original = "hello authenticator!".getBytes(StandardCharsets.UTF_8);
        assertThat(Totp.fromBase32(Totp.base32(original))).isEqualTo(original);
        assertThat(Totp.fromBase32("gezd gnbv=")).isEqualTo(Totp.fromBase32("GEZDGNBV")); // spaces, padding and case are tolerated
        assertThatThrownBy(() -> Totp.fromBase32("not base32!")).isInstanceOf(IllegalArgumentException.class);

        String a = Totp.newSecret();
        String b = Totp.newSecret();
        assertThat(a).matches("[A-Z2-7]{32}").isNotEqualTo(b); // 160 bits
    }

    @Test
    void acceptsTheCurrentAndNeighbouringStepsOnlyAndNeverTheSameStepTwice() {
        Instant now = Instant.ofEpochSecond(1_700_000_000L);
        long step = Totp.stepOf(now);

        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, step), now, null)).hasValue(step);
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, step - 1), now, null)).hasValue(step - 1); // phone clock a little slow
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, step + 1), now, null)).hasValue(step + 1); // a little fast
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, step - 2), now, null)).isEmpty();
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, step + 2), now, null)).isEmpty();

        // replay: a step at or before the last accepted one is refused
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, step), now, step)).isEmpty();
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, step - 1), now, step)).isEmpty();
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, step + 1), now, step)).hasValue(step + 1);
    }

    @Test
    void refusesAnythingThatIsNotSixDigits() {
        Instant now = Instant.ofEpochSecond(1_700_000_000L);
        for (String bad : new String[]{null, "", "12345", "1234567", "abcdef", "12 345", "１２３４５６", "123456\n"}) {
            OptionalLong result = Totp.verify(RFC_SECRET, bad, now, null);
            assertThat(result).as(String.valueOf(bad)).isEmpty();
        }
    }

    @Test
    void theAuthenticatorAddressHasEverythingAnAppNeeds() {
        String uri = Totp.otpauthUri("MealRelay", "asha+test@example.test", RFC_SECRET);

        assertThat(uri).startsWith("otpauth://totp/MealRelay:asha%2Btest%40example.test?")
                .contains("secret=" + RFC_SECRET).contains("issuer=MealRelay").contains("digits=6").contains("period=30");
    }

    // ---------- SecretBox ----------

    @Test
    void encryptsAndDecryptsAndTheStoredTextHidesTheSecret() {
        SecretBox box = new SecretBox(withKey(newKey()));

        String stored = box.encrypt(RFC_SECRET, "42");

        assertThat(box.isAvailable()).isTrue();
        assertThat(stored).startsWith("v1:").doesNotContain(RFC_SECRET);
        assertThat(box.decrypt(stored, "42")).isEqualTo(RFC_SECRET);
        assertThat(box.encrypt(RFC_SECRET, "42")).as("a fresh random IV every time").isNotEqualTo(stored);
    }

    @Test
    void aSecretCopiedToAnotherUserOrChangedOrFromAnotherKeyDoesNotDecrypt() {
        SecretBox box = new SecretBox(withKey(newKey()));
        String stored = box.encrypt(RFC_SECRET, "42");

        assertThatThrownBy(() -> box.decrypt(stored, "43")).isInstanceOf(IllegalStateException.class);
        char flipped = stored.charAt(stored.length() - 3) == 'A' ? 'B' : 'A';
        String tampered = stored.substring(0, stored.length() - 3) + flipped + stored.substring(stored.length() - 2);
        assertThatThrownBy(() -> box.decrypt(tampered, "42")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SecretBox(withKey(newKey())).decrypt(stored, "42")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> box.decrypt("plain text", "42")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> box.decrypt(null, "42")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void withoutAKeyNothingIsEncryptedAndTheFeatureIsUnavailable() {
        for (String none : new String[]{"", "   ", null}) {
            SecretBox box = new SecretBox(withKey(none));
            assertThat(box.isAvailable()).isFalse();
            assertThatThrownBy(() -> box.encrypt("secret", "1")).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> box.decrypt("v1:abc", "1")).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void aKeyThatIsNotExactly32BytesOfBase64StopsTheApplication() {
        assertThatThrownBy(() -> new SecretBox(withKey("not base64 !!"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SecretBox(withKey(Base64.getEncoder().encodeToString(new byte[16])))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SecretBox(withKey(Base64.getEncoder().encodeToString(new byte[33])))).isInstanceOf(IllegalStateException.class);
    }
}
