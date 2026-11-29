package com.mealrelay.dto;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * A freshly made delivery code, shown once to the volunteer. The QR image encodes only {@code link}, which holds
 * a random token and nothing about any person or food. It is serializable because it travels in a flash
 * attribute through one redirect.
 */
public record HandoverCode(String link, String qrImage, LocalDateTime expiresAt) implements Serializable {
}
