package com.mealrelay.controller;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.PickupView;
import com.mealrelay.exception.PickupConflictException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.HandoverTokens;
import com.mealrelay.service.PickupService;
import java.math.BigDecimal;
import java.time.ZoneId;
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
 * The recipient side of a pickup: collecting the food itself, cancelling an assignment, and confirming the
 * handover that a volunteer's QR code starts. URL access is limited to RECIPIENT by SecurityConfig.
 */
@Controller
@RequestMapping("/recipient")
public class RecipientPickupController {

    private final PickupService pickupService;
    private final ZoneId timeZone;

    public RecipientPickupController(PickupService pickupService, AppProperties properties) {
        this.pickupService = pickupService;
        this.timeZone = properties.timeZone();
    }

    @ModelAttribute("timeZone")
    String timeZone() {
        return timeZone.getId();
    }

    @PostMapping("/reservations/{id}/self-collect")
    public String selfCollect(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                              RedirectAttributes redirect) {
        return onReservation(redirect, id, () -> {
            pickupService.arrangeSelfCollection(user.getId(), id);
            redirect.addFlashAttribute("success",
                    "Noted: your organization will collect this food. It is no longer offered to volunteers.");
        });
    }

    @PostMapping("/assignments/{id}/picked-up")
    public String pickedUp(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                           @RequestParam Long reservationId, RedirectAttributes redirect) {
        return onReservation(redirect, reservationId, () -> {
            pickupService.markPickedUp(user.getId(), id);
            redirect.addFlashAttribute("success", "Marked as picked up. Confirm the delivery when it arrives.");
        });
    }

    @PostMapping("/assignments/{id}/cancel")
    public String cancel(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                         @RequestParam Long reservationId, @RequestParam(required = false) String reason,
                         RedirectAttributes redirect) {
        return onReservation(redirect, reservationId, () -> {
            pickupService.cancel(user.getId(), id, reason);
            redirect.addFlashAttribute("success", "Pickup cancelled. It is back on the volunteers' board.");
        });
    }

    @PostMapping("/assignments/{id}/fail")
    public String fail(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                       @RequestParam Long reservationId, @RequestParam(required = false) String reason,
                       RedirectAttributes redirect) {
        return onReservation(redirect, reservationId, () -> {
            pickupService.fail(user.getId(), id, reason);
            redirect.addFlashAttribute("success", "Marked as failed. The reason has been recorded.");
        });
    }

    /** Delivery confirmation when the recipient collected the food itself. */
    @PostMapping("/assignments/{id}/delivered")
    public String delivered(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                            @RequestParam Long reservationId, @RequestParam(required = false) String receivedQuantity,
                            @RequestParam(required = false) String notes, RedirectAttributes redirect) {
        return onReservation(redirect, reservationId, () -> {
            pickupService.confirmSelfDelivery(user.getId(), id, parseQuantity(receivedQuantity), notes);
            redirect.addFlashAttribute("success", "Delivery confirmed. Thank you.");
        });
    }

    // ---------- QR handover ----------

    /** The in-app scanner: the page's script reads the camera and sends what it finds to {@link #scan}. */
    @GetMapping("/scan")
    public String scanPage() {
        return "recipient/scan";
    }

    /**
     * Takes a scanned or pasted code (a link or the bare token) and opens the handover page for it. Only the
     * token is taken from the text, and the redirect is always to this site, so a link to somewhere else is never
     * followed.
     */
    @PostMapping("/scan")
    public String scan(@RequestParam(required = false) String code, RedirectAttributes redirect) {
        String token = HandoverTokens.extract(code);
        if (token == null) {
            redirect.addFlashAttribute("error",
                    "That does not look like a MealRelay delivery code. Scan the volunteer's QR code or paste the link under it.");
            return "redirect:/recipient/scan";
        }
        return "redirect:/recipient/handover/" + token;
    }

    /** Where a scanned QR code lands. Shows what is being handed over; nothing changes until the form is sent. */
    @GetMapping("/handover/{token}")
    public String handover(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable String token,
                           Model model) {
        try {
            model.addAttribute("preview", pickupService.previewHandover(user.getId(), token));
            model.addAttribute("token", token);
        } catch (PickupConflictException e) {
            model.addAttribute("error", e.getMessage());
        }
        return "recipient/handover";
    }

    @PostMapping("/handover")
    public String confirmHandover(@AuthenticationPrincipal MealRelayUserDetails user, @RequestParam String token,
                                  @RequestParam(required = false) String receivedQuantity,
                                  @RequestParam(required = false) String notes, RedirectAttributes redirect) {
        try {
            PickupView done = pickupService.confirmHandover(user.getId(), token, parseQuantity(receivedQuantity), notes);
            redirect.addFlashAttribute("success", "Handover confirmed. The donation is complete. Thank you!");
            return "redirect:/recipient/reservations/" + done.reservationId();
        } catch (PickupConflictException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            // only a well-formed token is put back into the address
            return HandoverTokens.hasValidShape(token) ? "redirect:/recipient/handover/" + token : "redirect:/recipient/home";
        }
    }

    private static BigDecimal parseQuantity(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(text.trim());
        } catch (NumberFormatException e) {
            throw new PickupConflictException(PickupConflictException.Reason.INVALID_QUANTITY,
                    "Enter the quantity as a number, for example 4.5.");
        }
    }

    private String onReservation(RedirectAttributes redirect, Long reservationId, Runnable action) {
        try {
            action.run();
        } catch (PickupConflictException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/recipient/reservations/" + reservationId;
    }
}
