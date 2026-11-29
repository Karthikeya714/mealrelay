package com.mealrelay.controller;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.ReservationView;
import com.mealrelay.exception.ReservationConflictException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.PickupService;
import com.mealrelay.service.ReservationService;
import java.time.ZoneId;
import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Recipient pages for reserving a donation and managing reservations. URL access is limited to RECIPIENT by
 * SecurityConfig. The browser sends only an id; every rule is decided by {@link ReservationService}.
 */
@Controller
@RequestMapping("/recipient")
public class RecipientReservationController {

    private final ReservationService reservationService;
    private final PickupService pickupService;
    private final ZoneId timeZone;

    public RecipientReservationController(ReservationService reservationService, PickupService pickupService,
                                          AppProperties properties) {
        this.reservationService = reservationService;
        this.pickupService = pickupService;
        this.timeZone = properties.timeZone();
    }

    @ModelAttribute("timeZone")
    String timeZone() {
        return timeZone.getId();
    }

    /** Post-redirect-get, so reloading the page after reserving never submits the form again. */
    @PostMapping("/donations/{id}/reserve")
    public String reserve(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                          RedirectAttributes redirect) {
        try {
            ReservationView reservation = reservationService.reserve(user.getId(), id);
            redirect.addFlashAttribute("success",
                    "Reserved. The pickup address is shown below; please collect before the deadline.");
            return "redirect:/recipient/reservations/" + reservation.id();
        } catch (ReservationConflictException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/recipient/donations";
        }
    }

    @GetMapping("/reservations")
    public String list(@AuthenticationPrincipal MealRelayUserDetails user,
                       @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size,
                       Model model) {
        Page<ReservationView> reservations = reservationService.listForRecipient(user.getId(), page, size);
        model.addAttribute("page", reservations);
        return "recipient/reservations";
    }

    @GetMapping("/reservations/{id}")
    public String detail(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id, Model model) {
        model.addAttribute("reservation", reservationService.get(user.getId(), id));
        model.addAttribute("pickups", pickupService.forReservation(user.getId(), id));
        return "recipient/reservation-detail";
    }

    @PostMapping("/reservations/{id}/cancel")
    public String cancel(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                         @RequestParam(required = false) String reason, RedirectAttributes redirect) {
        try {
            reservationService.cancel(user.getId(), id, reason);
            redirect.addFlashAttribute("success", "Reservation released. The donation is available to others again.");
        } catch (ReservationConflictException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/recipient/reservations/" + id;
    }
}
