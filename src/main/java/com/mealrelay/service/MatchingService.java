package com.mealrelay.service;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.HiddenReason;
import com.mealrelay.dto.MatchCriteria;
import com.mealrelay.dto.MatchSort;
import com.mealrelay.dto.Recommendation;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Organization;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.DonationSpecifications;
import com.mealrelay.repository.FoodDonationRepository;
import com.mealrelay.service.matching.MatchEvaluation;
import com.mealrelay.service.matching.MatchScorer;
import com.mealrelay.service.matching.MatchingProperties;
import com.mealrelay.service.matching.RecipientProfile;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finds and ranks the available donations that suit a verified recipient. This is read-only: it never
 * changes a donation or creates a reservation (reservation is Phase 5). Scoring rules are in
 * {@link MatchScorer} and documented in docs/matching.md.
 */
@Service
public class MatchingService {

    private final FoodDonationRepository donations;
    private final RecipientEligibilityService eligibility;
    private final MatchScorer scorer;
    private final MatchingProperties properties;
    private final Clock clock;
    private final ZoneId zone;

    public MatchingService(FoodDonationRepository donations, RecipientEligibilityService eligibility,
                           MatchScorer scorer, MatchingProperties properties, Clock clock, AppProperties appProperties) {
        this.donations = donations;
        this.eligibility = eligibility;
        this.scorer = scorer;
        this.properties = properties;
        this.clock = clock;
        this.zone = appProperties.timeZone();
    }

    /**
     * The eligible donations for this recipient, filtered, ranked and paged.
     *
     * @throws com.mealrelay.exception.OrganizationNotVerifiedException unless the recipient's organization is verified
     */
    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional(readOnly = true)
    public Page<Recommendation> recommend(Long userId, MatchCriteria criteria) {
        Organization organization = eligibility.requireVerifiedRecipient(userId);
        RecipientProfile profile = RecipientProfile.from(organization);
        Instant now = clock.instant();

        List<Recommendation> ranked = candidates(criteria, now).stream()
                .filter(donation -> donation.getDonor().isEnabled())
                .map(donation -> new Scored(donation, scorer.evaluate(profile, donation, now,
                        criteria.requestedQuantity(), criteria.requestedUnit())))
                .filter(scored -> scored.evaluation().eligible())
                .filter(scored -> withinDistanceFilter(scored.evaluation().distanceKm(), criteria.maxDistanceKm()))
                .sorted(comparator(criteria.sort()))
                .map(this::toRecommendation)
                .toList();

        int from = (int) Math.min((long) criteria.page() * criteria.size(), ranked.size());
        int to = Math.min(from + criteria.size(), ranked.size());
        return new PageImpl<>(ranked.subList(from, to), PageRequest.of(criteria.page(), criteria.size()), ranked.size());
    }

    /**
     * Why open donations are <i>not</i> shown to this recipient, grouped by reason with a count, most common first.
     * It uses the same candidates and the same rules as {@link #recommend}, so the counts add up with the list. It
     * reveals only reasons and numbers, never which donations they are.
     *
     * @throws com.mealrelay.exception.OrganizationNotVerifiedException unless the recipient's organization is verified
     */
    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional(readOnly = true)
    public List<HiddenReason> hiddenReasons(Long userId, MatchCriteria criteria) {
        Organization organization = eligibility.requireVerifiedRecipient(userId);
        RecipientProfile profile = RecipientProfile.from(organization);
        Instant now = clock.instant();

        Map<String, Long> counts = new LinkedHashMap<>();
        for (FoodDonation donation : candidates(criteria, now)) {
            if (!donation.getDonor().isEnabled()) {
                continue;
            }
            MatchEvaluation evaluation = scorer.evaluate(profile, donation, now, criteria.requestedQuantity(),
                    criteria.requestedUnit());
            if (!evaluation.eligible()) {
                counts.merge(evaluation.exclusionReason(), 1L, Long::sum);
            } else if (!withinDistanceFilter(evaluation.distanceKm(), criteria.maxDistanceKm())) {
                counts.merge("Farther than the \"Within\" distance you chose (" + criteria.maxDistanceKm() + " km)", 1L, Long::sum);
            }
        }
        return counts.entrySet().stream()
                .map(e -> new HiddenReason(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(HiddenReason::count).reversed().thenComparing(HiddenReason::reason))
                .toList();
    }

    /** The best few matches, for the recipient's home page. */
    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional(readOnly = true)
    public List<Recommendation> topRecommendations(Long userId, int count) {
        return recommend(userId, MatchCriteria.top(count)).getContent();
    }

    /**
     * One donation as this recipient would see it, with its explanation.
     *
     * @throws ResourceNotFoundException if the donation does not exist or is not eligible for this recipient
     *                                   (the two cases look the same, so listing ids reveals nothing)
     */
    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional(readOnly = true)
    public Recommendation get(Long userId, Long donationId) {
        Organization organization = eligibility.requireVerifiedRecipient(userId);
        RecipientProfile profile = RecipientProfile.from(organization);
        FoodDonation donation = donations.findById(donationId)
                .filter(d -> d.getDonor().isEnabled())
                .orElseThrow(() -> new ResourceNotFoundException("Donation not found"));
        MatchEvaluation evaluation = scorer.evaluate(profile, donation, clock.instant(), null, null);
        if (!evaluation.eligible()) {
            throw new ResourceNotFoundException("Donation not found");
        }
        return toRecommendation(new Scored(donation, evaluation));
    }

    // ---------- internals ----------

    /** Database pre-selection: only open, in-time donations that pass the filters, oldest deadline first. */
    private List<FoodDonation> candidates(MatchCriteria criteria, Instant now) {
        Instant latest = criteria.deadlineWithinHours() == null
                ? null : now.plus(criteria.deadlineWithinHours(), ChronoUnit.HOURS);
        Specification<FoodDonation> spec = Specification.allOf(
                DonationSpecifications.hasStatus(DonationStatus.AVAILABLE),
                DonationSpecifications.deadlineAfter(now),
                DonationSpecifications.hasCategory(criteria.category()),
                DonationSpecifications.quantityAtLeast(criteria.minQuantity()),
                DonationSpecifications.quantityAtMost(criteria.maxQuantity()),
                DonationSpecifications.deadlineAtOrBefore(latest));
        Sort order = Sort.by(Sort.Order.asc("pickupDeadline"), Sort.Order.asc("id"));
        return donations.findAll(spec, PageRequest.of(0, properties.maxCandidates(), order)).getContent();
    }

    private static boolean withinDistanceFilter(Double distanceKm, Integer maxDistanceKm) {
        if (maxDistanceKm == null) {
            return true;
        }
        return distanceKm != null && distanceKm <= maxDistanceKm;
    }

    /** Every order ends with deadline and id, so the same data always gives the same order. */
    private static Comparator<Scored> comparator(MatchSort sort) {
        Comparator<Scored> byDeadline = Comparator
                .comparing((Scored s) -> s.donation().getPickupDeadline())
                .thenComparing(s -> s.donation().getId());
        return switch (sort) {
            case RECOMMENDED -> Comparator.comparingInt((Scored s) -> s.evaluation().score()).reversed()
                    .thenComparing(byDeadline);
            case DEADLINE -> byDeadline;
            case DISTANCE -> Comparator
                    .comparing((Scored s) -> s.evaluation().distanceKm(), Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(byDeadline);
        };
    }

    private Recommendation toRecommendation(Scored scored) {
        FoodDonation d = scored.donation();
        MatchEvaluation e = scored.evaluation();
        String donorName = d.getDonorOrganization() != null ? d.getDonorOrganization().getName() : "Individual donor";
        return new Recommendation(d.getId(), d.getTitle(), d.getDescription(), d.getFoodCategory(), d.getQuantity(),
                d.getUnit(), d.getStorageRequirement(), d.getHandlingNotes(), d.getAllergenInfo(),
                LocalDateTime.ofInstant(d.getPreparedAt(), zone), LocalDateTime.ofInstant(d.getPickupDeadline(), zone),
                d.getPickupCity(), donorName, e.distanceKm(), e.minutesLeft(), e.score(), e.reasons());
    }

    private record Scored(FoodDonation donation, MatchEvaluation evaluation) {
    }
}
