package com.mealrelay.controller;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.DonationForm;
import com.mealrelay.dto.DonationSearchCriteria;
import com.mealrelay.dto.DonationSort;
import com.mealrelay.dto.DonationView;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.StorageRequirement;
import com.mealrelay.exception.DonationValidationException;
import com.mealrelay.exception.InvalidDonationStateException;
import com.mealrelay.exception.ReservationConflictException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.DonationService;
import com.mealrelay.service.PickupService;
import com.mealrelay.service.ReservationService;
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
 * Donor pages for managing surplus-food listings. URL access is limited to DONOR by SecurityConfig;
 * every rule (ownership, validation, allowed states) is enforced by {@link DonationService}.
 */
@Controller
@RequestMapping("/donor")
public class DonorDonationController {

    private static final String FORM_VIEW = "donor/donation-form";
    private static final String CONFLICT_MESSAGE =
            "This donation was changed by someone else just now. Please review it and try again.";

    private final DonationService donationService;
    private final ReservationService reservationService;
    private final PickupService pickupService;
    private final ZoneId timeZone;

    public DonorDonationController(DonationService donationService, ReservationService reservationService,
                                   PickupService pickupService, AppProperties properties) {
        this.donationService = donationService;
        this.reservationService = reservationService;
        this.pickupService = pickupService;
        this.timeZone = properties.timeZone();
    }

    /** Only these fields may be bound from a request, so status, owner and id can never be set from outside. */
    @InitBinder("form")
    void restrictBinding(WebDataBinder binder) {
        binder.setAllowedFields("title", "description", "foodCategory", "quantity", "unit", "preparedAt",
                "storageRequirement", "handlingNotes", "allergenInfo", "pickupAddressLine", "pickupCity",
                "pickupPostalCode", "deviceLatitude", "deviceLongitude", "pickupDeadline");
    }

    @ModelAttribute("categories")
    FoodCategory[] categories() {
        return FoodCategory.values();
    }

    @ModelAttribute("units")
    QuantityUnit[] units() {
        return QuantityUnit.values();
    }

    @ModelAttribute("storageRequirements")
    StorageRequirement[] storageRequirements() {
        return StorageRequirement.values();
    }

    @ModelAttribute("statuses")
    DonationStatus[] statuses() {
        return DonationStatus.values();
    }

    @ModelAttribute("sorts")
    DonationSort[] sorts() {
        return DonationSort.values();
    }

    @ModelAttribute("timeZone")
    ZoneId timeZone() {
        return timeZone;
    }

    // ---------- dashboard and list ----------

    @GetMapping("/home")
    public String dashboard(@AuthenticationPrincipal MealRelayUserDetails user, Model model) {
        Map<DonationStatus, Long> counts = donationService.statusCounts(user.getId());
        model.addAttribute("counts", counts);
        model.addAttribute("total", counts.values().stream().mapToLong(Long::longValue).sum());
        return "donor/home";
    }

    @GetMapping("/donations")
    public String list(@AuthenticationPrincipal MealRelayUserDetails user,
                       @RequestParam(required = false) DonationStatus status,
                       @RequestParam(required = false) FoodCategory category,
                       @RequestParam(name = "q", required = false) String text,
                       @RequestParam(defaultValue = "CREATED") DonationSort sort,
                       @RequestParam(defaultValue = "desc") String dir,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(defaultValue = "10") int size,
                       Model model) {
        DonationSearchCriteria criteria = new DonationSearchCriteria(status, category, text, sort,
                !"asc".equalsIgnoreCase(dir), page, size);
        Page<DonationView> result = donationService.listOwn(user.getId(), criteria);
        model.addAttribute("criteria", criteria);
        model.addAttribute("page", result);
        return "donor/donations";
    }

    // ---------- create ----------

    @GetMapping("/donations/new")
    public String newForm(Model model) {
        model.addAttribute("form", new DonationForm());
        model.addAttribute("editing", false);
        return FORM_VIEW;
    }

    @PostMapping("/donations")
    public String create(@AuthenticationPrincipal MealRelayUserDetails user,
                         @ModelAttribute("form") DonationForm form, BindingResult bindingResult,
                         Model model, RedirectAttributes redirect) {
        if (!bindingResult.hasErrors()) {
            try {
                DonationView created = donationService.create(user.getId(), form);
                redirect.addFlashAttribute("success",
                        "Draft saved. Check the details, then publish it when you are ready.");
                return "redirect:/donor/donations/" + created.id();
            } catch (DonationValidationException e) {
                reject(bindingResult, e);
            }
        }
        model.addAttribute("editing", false);
        return FORM_VIEW;
    }

    // ---------- view and edit ----------

    @GetMapping("/donations/{id}")
    public String detail(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id, Model model) {
        model.addAttribute("donation", donationService.get(user.getId(), id));
        model.addAttribute("reservations", reservationService.historyForDonation(user.getId(), id));
        model.addAttribute("pickups", pickupService.forDonation(user.getId(), id));
        return "donor/donation-detail";
    }

    @GetMapping("/donations/{id}/edit")
    public String editForm(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                           Model model, RedirectAttributes redirect) {
        try {
            model.addAttribute("form", donationService.getForEdit(user.getId(), id));
        } catch (InvalidDonationStateException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/donor/donations/" + id;
        }
        model.addAttribute("editing", true);
        model.addAttribute("donationId", id);
        return FORM_VIEW;
    }

    @PostMapping("/donations/{id}")
    public String update(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                         @ModelAttribute("form") DonationForm form, BindingResult bindingResult,
                         Model model, RedirectAttributes redirect) {
        if (!bindingResult.hasErrors()) {
            try {
                donationService.update(user.getId(), id, form);
                redirect.addFlashAttribute("success", "Changes saved.");
                return "redirect:/donor/donations/" + id;
            } catch (DonationValidationException e) {
                reject(bindingResult, e);
            } catch (InvalidDonationStateException e) {
                redirect.addFlashAttribute("error", e.getMessage());
                return "redirect:/donor/donations/" + id;
            } catch (ObjectOptimisticLockingFailureException e) {
                redirect.addFlashAttribute("error", CONFLICT_MESSAGE);
                return "redirect:/donor/donations/" + id;
            }
        }
        model.addAttribute("editing", true);
        model.addAttribute("donationId", id);
        return FORM_VIEW;
    }

    // ---------- publish and cancel ----------

    @PostMapping("/donations/{id}/publish")
    public String publish(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                          RedirectAttributes redirect) {
        try {
            donationService.publish(user.getId(), id);
            redirect.addFlashAttribute("success", "Published. Verified recipients can now see this donation.");
        } catch (DonationValidationException e) {
            redirect.addFlashAttribute("error", "Cannot publish yet: " + String.join(" ", e.getErrors().values()));
        } catch (InvalidDonationStateException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        } catch (ObjectOptimisticLockingFailureException e) {
            redirect.addFlashAttribute("error", CONFLICT_MESSAGE);
        }
        return "redirect:/donor/donations/" + id;
    }

    @PostMapping("/donations/{id}/cancel")
    public String cancel(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                         RedirectAttributes redirect) {
        try {
            donationService.cancel(user.getId(), id);
            redirect.addFlashAttribute("success", "Donation cancelled.");
        } catch (InvalidDonationStateException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        } catch (ObjectOptimisticLockingFailureException e) {
            redirect.addFlashAttribute("error", CONFLICT_MESSAGE);
        }
        return "redirect:/donor/donations/" + id;
    }

    /** The donor takes back a reservation (for example the food cannot be handed over). A reason is required. */
    @PostMapping("/donations/{donationId}/reservations/{reservationId}/release")
    public String releaseReservation(@AuthenticationPrincipal MealRelayUserDetails user,
                                     @PathVariable Long donationId, @PathVariable Long reservationId,
                                     @RequestParam(required = false) String reason, RedirectAttributes redirect) {
        try {
            reservationService.cancel(user.getId(), reservationId, reason);
            redirect.addFlashAttribute("success", "Reservation released. The donation is available again.");
        } catch (ReservationConflictException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/donor/donations/" + donationId;
    }

    private static void reject(BindingResult bindingResult, DonationValidationException e) {
        List<Map.Entry<String, String>> entries = List.copyOf(e.getErrors().entrySet());
        for (Map.Entry<String, String> entry : entries) {
            bindingResult.rejectValue(entry.getKey(), "invalid", entry.getValue());
        }
    }
}
