package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HandoverTokensAndQrTests {

    @Test
    void tokensAreLongUrlSafeAndWellFormed() {
        String token = HandoverTokens.newToken();

        assertThat(token).hasSize(43).matches("[A-Za-z0-9_-]+");
        assertThat(HandoverTokens.hasValidShape(token)).isTrue();
    }

    @Test
    void tokensAreUnpredictable() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 5000; i++) {
            assertThat(seen.add(HandoverTokens.newToken())).as("duplicate token").isTrue();
        }
    }

    @Test
    void tokensUseTheWholeAlphabetNotACounter() {
        // 100 tokens of 43 characters should contain well over 40 different characters if they are random
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            all.append(HandoverTokens.newToken());
        }
        assertThat(all.chars().distinct().count()).isGreaterThan(55);
    }

    @Test
    void badShapesAreRejectedBeforeAnyLookup() {
        for (String bad : new String[]{null, "", "short", "x".repeat(42), "x".repeat(44), "a/b".repeat(15),
                "x".repeat(42) + "!", "x".repeat(42) + " ", "<script>".repeat(6)}) {
            assertThat(HandoverTokens.hasValidShape(bad)).as(String.valueOf(bad)).isFalse();
        }
    }

    @Test
    void theTokenIsFoundInALinkOrWhenPastedBare() {
        String token = HandoverTokens.newToken();

        for (String text : new String[]{
                token,
                "  " + token + "\n",
                "https://app.test/recipient/handover/" + token,
                "http://172.16.32.31:8080/recipient/handover/" + token + "/",
                "http://localhost:8080/recipient/handover/" + token + "?x=1#top",
                "see this: /recipient/handover/" + token + " thanks"}) {
            assertThat(HandoverTokens.extract(text)).as(text).isEqualTo(token);
        }
    }

    @Test
    void textWithoutAWholeTokenGivesNothing() {
        String token = HandoverTokens.newToken();

        for (String text : new String[]{null, "", "   ", "hello", "https://app.test/recipient/handover/",
                "https://app.test/recipient/handover/" + token.substring(1),
                "https://app.test/other/" + token, token + "x", "x" + token,
                "https://app.test/recipient/handover/<script>", "https://app.test/recipient/handover#", "https://app.test/recipient/handoverX" + token}) {
            assertThat(HandoverTokens.extract(text)).as(String.valueOf(text)).isNull();
        }
    }

    @Test
    void theHashIs64HexCharactersIsStableAndDoesNotRevealTheToken() {
        String token = HandoverTokens.newToken();

        String hash = HandoverTokens.hash(token);

        assertThat(hash).hasSize(64).matches("[0-9a-f]+").isEqualTo(HandoverTokens.hash(token));
        assertThat(hash).doesNotContain(token);
        assertThat(HandoverTokens.hash(token + "x")).isNotEqualTo(hash);
    }

    @Test
    void theQrCodeIsARealImageThatReadsBackAsExactlyTheText() throws Exception {
        QrCodeRenderer renderer = new QrCodeRenderer();
        String text = "https://mealrelay.example/recipient/handover#" + HandoverTokens.newToken();

        String dataUri = renderer.toPngDataUri(text);

        assertThat(dataUri).startsWith("data:image/png;base64,");
        BufferedImage image = QrTestSupport.image(dataUri);
        assertThat(image.getWidth()).isEqualTo(280);
        assertThat(image.getHeight()).isEqualTo(280);
        assertThat(QrTestSupport.decode(dataUri)).isEqualTo(text);
    }
}
