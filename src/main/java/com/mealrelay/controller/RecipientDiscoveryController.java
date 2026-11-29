package com.mealrelay.controller;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.MatchCriteria;
import com.mealrelay.dto.MatchSort;
import com.mealrelay.dto.Recommendation;
import com.mealrelay.dto.RecipientProfileForm;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.ProfileValidationException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.MatchingService;
import com.mealrelay.service.RecipientEligibilityService;
import com.mealrelay.service.RecipientProfileService;
import com.mealrelay.service.ReservationService;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Recipient pages: home with the best matches, the filterable list of recommendations, one donation with
 * its explanation, and the matching profile. URL access is limited to RECIPIENT by SecurityConfig; the
 * eligibility and ranking rules live in {@link MatchingService}.
 */
@Controller
@RequestMapping("/recipient")
public class RecipientDiscoveryController {

    private static final int HOME_PICKS = 5;
    private static final String PROFILE_VIEW = "recipient/profile";

    private final MatchingService matchingService;
    private final RecipientEligibilityService eligibilityService;
    private final RecipientProfileService profileService;
    private final ReservationService reservationService;
    private final ZoneId timeZone;

    public RecipientDiscoveryController(MatchingService matchingService,
                                        RecipientEligibilityService eligibilityService,
                                        RecipientProfileService profileService,
                                        ReservationService reservationService, AppProperties properties) {
        this.reservationService = reservationService;
        this.matchingService = matchingService;
        this.eligibilityService = eligibilityService;
        this.profileService = profileService;
        this.timeZone = properties.timeZone();
    }

    /** Only these fields may be bound, so an organization's verification status or id cannot be posted. */
    @InitBinder("form")
    void restrictBinding(WebDataBinder binder) {
        binder.setAllowedFields("addressLine", "city", "postalCode", "maxTravelKm", "hasRefrigeration", "hasFreezer",
                "preferredCategories", "contactPhone");
    }

    @ModelAttribute("categories")
    FoodCategory[] categories() {
        return FoodCategory.values();
    }

    @ModelAttribute("units")
    QuantityUnit[] units() {
        return QuantityUnit.values();
    }

    @ModelAttribute("sorts")
    MatchSort[] sorts() {
        return MatchSort.values();
    }

    @ModelAttribute("timeZone")
    String timeZone() {
        return timeZone.getId();
    }

    // ---------- home ----------

    @GetMapping("/home")
    public String home(@AuthenticationPrincipal MealRelayUserDetails user, Model model) {
        VerificationStatus status = eligibilityService.verificationStatusOf(user.getId());
        model.addAttribute("verificationStatus", status);
        boolean verified = status == VerificationStatus.VERIFIED;
        model.addAttribute("picks", verified ? matchingService.topRecommendations(user.getId(), HOME_PICKS) : List.of());
        model.addAttribute("hidden", verified ? matchingService.hiddenReasons(user.getId(), MatchCriteria.top(HOME_PICKS)) : List.of());
        model.addAttribute("hasLocation", profileService.hasLocation(user.getId()));
        model.addAttribute("activeReservations", reservationService.activeCount(user.getId()));
        return "recipient/home";
    }

    // ---------- discovery ----------

    @GetMapping("/donations")
    public String donations(@AuthenticationPrincipal MealRelayUserDetails user,
                            @RequestParam(required = false) FoodCategory category,
                            @RequestParam(required = false) BigDecimal minQuantity,
                            @RequestParam(required = false) BigDecimal maxQuantity,
                            @RequestParam(required = false) Integer deadlineWithinHours,
                            @RequestParam(required = false) Integer maxDistanceKm,
                            @RequestParam(required = false) BigDecimal requestedQuantity,
                            @RequestParam(required = false) QuantityUnit requestedUnit,
                            @RequestParam(required = false) MatchSort sort,
                            @RequestParam(defaultValue = "0") int page,
                            @RequestParam(defaultValue = "10") int size, Model model) {
        MatchCriteria criteria = new MatchCriteria(category, minQuantity, maxQuantity, deadlineWithinHours,
                maxDistanceKm, requestedQuantity, requestedUnit, sort, page, size);
        VerificationStatus status = eligibilityService.verificationStatusOf(user.getId());
        model.addAttribute("criteria", criteria);
        model.addAttribute("verificationStatus", status);
        model.addAttribute("hasLocation", profileService.hasLocation(user.getId()));
        if (status == VerificationStatus.VERIFIED) {
            Page<Recommendation> results = matchingService.recommend(user.getId(), criteria);
            model.addAttribute("page", results);
            model.addAttribute("hidden", matchingService.hiddenReasons(user.getId(), criteria));
        }
        return "recipient/donations";
    }

    @GetMapping("/donations/{id}")
    public String donation(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id, Model model) {
        model.addAttribute("donation", matchingService.get(user.getId(), id));
        return "recipient/donation-detail";
    }

    // ---------- profile ----------

    @GetMapping("/profile")
    public String profile(@AuthenticationPrincipal MealRelayUserDetails user, Model model) {
        model.addAttribute("form", profileService.get(user.getId()));
        return PROFILE_VIEW;
    }

    @PostMapping("/profile")
    public String saveProfile(@AuthenticationPrincipal MealRelayUserDetails user,
                              @ModelAttribute("form") RecipientProfileForm form, BindingResult bindingResult,
                              RedirectAttributes redirect, Model model) {
        if (!bindingResult.hasErrors()) {
            try {
                boolean located = profileService.update(user.getId(), form);
                redirect.addFlashAttribute("success", "Profile saved. Your matches now use these details.");
                if (!located) {
                    redirect.addFlashAttribute("warning", "We could not find that address on the map, so distances "
                            + "are not calculated yet. Check the address and city, and save again.");
                }
                return "redirect:/recipient/profile";
            } catch (ProfileValidationException e) {
                for (Map.Entry<String, String> error : e.getErrors().entrySet()) {
                    bindingResult.rejectValue(error.getKey(), "invalid", error.getValue());
                }
            } catch (ObjectOptimisticLockingFailureException e) {
                model.addAttribute("error",
                        "Your organization profile was changed by someone else just now. Please try again.");
            }
        }
        return PROFILE_VIEW;
    }
}
