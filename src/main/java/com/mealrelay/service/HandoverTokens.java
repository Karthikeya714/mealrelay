package com.mealrelay.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Creates and fingerprints handover tokens. A token is 256 random bits from the operating system's secure random
 * generator, written in URL-safe base64 (43 characters). It carries no information about people or food. Only its
 * SHA-256 hash is stored, so the database alone cannot be used to confirm a delivery.
 */
public final class HandoverTokens {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern SHAPE = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final String LINK_MARKER = "/recipient/handover";

    private HandoverTokens() {
    }

    public static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** True if the text could be a token, so obviously wrong input is rejected before touching the database. */
    public static boolean hasValidShape(String token) {
        return token != null && SHAPE.matcher(token).matches();
    }

    /**
     * Finds the token in what a person scanned or pasted: the full link ({@code .../recipient/handover#<token>}),
     * the link with a trailing slash, query or fragment, or the bare token. Only the token is used afterwards, so
     * a pasted link to another website is never followed.
     *
     * @return the token, or null if the text holds none
     */
    public static String extract(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (hasValidShape(trimmed)) {
            return trimmed;
        }
        int marker = trimmed.indexOf(LINK_MARKER);
        if (marker < 0) {
            return null;
        }
        // the link is ".../recipient/handover#<token>" (the token after "#" is never sent to the server by a browser);
        // the older ".../recipient/handover/<token>" form is still understood when someone pastes it
        int start = marker + LINK_MARKER.length();
        if (start >= trimmed.length() || (trimmed.charAt(start) != '#' && trimmed.charAt(start) != '/')) {
            return null;
        }
        String rest = trimmed.substring(start + 1);
        int end = 0;
        while (end < rest.length() && isTokenCharacter(rest.charAt(end))) {
            end++;
        }
        String candidate = rest.substring(0, end);
        return hasValidShape(candidate) ? candidate : null;
    }

    private static boolean isTokenCharacter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-';
    }

    public static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }
}
