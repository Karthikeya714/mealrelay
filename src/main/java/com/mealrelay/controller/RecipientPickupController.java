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
     * Takes a scanned or pasted code (a link or the bare token) and shows the handover page for it. The token travels
     * in the request body and the answer is the page itself (not a redirect), so it is never part of an address that
     * a proxy or the browser history would keep. Only the token is taken from the text, so a link to another website
     * is never followed.
     */
    @PostMapping("/scan")
    public String scan(@AuthenticationPrincipal MealRelayUserDetails user, @RequestParam(required = false) String code,
                       Model model, RedirectAttributes redirect) {
        String token = HandoverTokens.extract(code);
        if (token == null) {
            redirect.addFlashAttribute("error",
                    "That does not look like a MealRelay delivery code. Scan the volunteer's QR code or paste the link under it.");
            return "redirect:/recipient/scan";
        }
        return showHandover(user, token, model);
    }

    /**
     * Where the volunteer's QR code lands ({@code /recipient/handover#<token>}). The token is after the "#", so the
     * browser does not send it here; a small script on the page reads it and sends it to {@link #preview} in a form.
     */
    @GetMapping("/handover")
    public String handoverOpen() {
        return "recipient/handover-open";
    }

    /** The same preview for a code typed or pasted on the landing page (the token is in the request body). */
    @PostMapping("/handover/preview")
    public String preview(@AuthenticationPrincipal MealRelayUserDetails user, @RequestParam(required = false) String code,
                          Model model) {
        String token = HandoverTokens.extract(code);
        if (token == null) {
            model.addAttribute("error", "That does not look like a MealRelay delivery code.");
            return "recipient/handover-open";
        }
        return showHandover(user, token, model);
    }

    /** Shows what is being handed over; nothing changes until the confirmation form is sent. */
    private String showHandover(MealRelayUserDetails user, String token, Model model) {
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
            // the token is not put back into an address; the person scans or pastes the code again if it is still valid
            return "redirect:/recipient/handover";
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
