package com.mealrelay.dto;

/**
 * Why some open donations are not shown to a recipient, and how many. It carries only a reason and a count, never
 * a donation's title, place or donor, because the recipient is not allowed to see those donations.
 */
public record HiddenReason(String reason, long count) {
}
