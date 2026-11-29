package com.mealrelay.service.matching;

import com.mealrelay.dto.MatchReason;
import java.util.List;

/**
 * The outcome of judging one donation for one recipient: either excluded (with the reason) or scored
 * (with the explanation).
 *
 * @param exclusionReason null when eligible
 * @param score           0 to 100, meaningful only when eligible
 * @param distanceKm      null when unknown
 */
public record MatchEvaluation(boolean eligible, String exclusionReason, int score, List<MatchReason> reasons,
                              Double distanceKm, long minutesLeft) {

    static MatchEvaluation excluded(String reason, Double distanceKm, long minutesLeft) {
        return new MatchEvaluation(false, reason, 0, List.of(), distanceKm, minutesLeft);
    }

    static MatchEvaluation scored(int score, List<MatchReason> reasons, Double distanceKm, long minutesLeft) {
        return new MatchEvaluation(true, null, score, List.copyOf(reasons), distanceKm, minutesLeft);
    }
}
