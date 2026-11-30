package com.mealrelay.controller;

import com.mealrelay.exception.AccountSecurityException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.MfaService;
import com.mealrelay.service.MfaService.Enrollment;
import com.mealrelay.service.QrCodeRenderer;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * "Account security" for any signed-in person: turn two-factor sign-in on or off and renew the recovery codes. The
 * pages that show a secret or recovery codes are answers to a form post (never an address that could be opened again),
 * and signed-in pages are sent with {@code Cache-Control: no-store}. The rules live in {@link MfaService}.
 */
@Controller
public class AccountSecurityController {

    private final MfaService mfa;
    private final QrCodeRenderer qrCodes;

    public AccountSecurityController(MfaService mfa, QrCodeRenderer qrCodes) {
        this.mfa = mfa;
        this.qrCodes = qrCodes;
    }

    @GetMapping("/account/security")
    public String overview(@AuthenticationPrincipal MealRelayUserDetails user, Model model) {
        model.addAttribute("email", user.getUsername());
        model.addAttribute("mfaOn", mfa.isEnabled(user.getId()));
        model.addAttribute("mfaAvailable", mfa.isAvailable());
        model.addAttribute("recoveryLeft", mfa.unusedRecoveryCodes(user.getId()));
        return "account/security";
    }

    @PostMapping("/account/security/mfa/start")
    public String start(@AuthenticationPrincipal MealRelayUserDetails user, Model model, RedirectAttributes redirect) {
        try {
            Enrollment enrollment = mfa.beginEnrollment(user.getId());
            model.addAttribute("secret", enrollment.secret());
            model.addAttribute("qrImage", qrCodes.toPngDataUri(enrollment.otpauthUri()));
            return "account/mfa-setup";
        } catch (AccountSecurityException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/account/security";
        }
    }

    @PostMapping("/account/security/mfa/confirm")
    public String confirm(@AuthenticationPrincipal MealRelayUserDetails user, @RequestParam(required = false) String code,
                          Model model, RedirectAttributes redirect) {
        try {
            List<String> codes = mfa.confirmEnrollment(user.getId(), code);
            model.addAttribute("recoveryCodes", codes);
            model.addAttribute("title", "Two-factor sign-in is on");
            return "account/recovery-codes";
        } catch (AccountSecurityException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/account/security";
        }
    }

    @PostMapping("/account/security/mfa/disable")
    public String disable(@AuthenticationPrincipal MealRelayUserDetails user, @RequestParam(required = false) String password,
                          @RequestParam(required = false) String code, RedirectAttributes redirect) {
        try {
            mfa.disable(user.getId(), password, code);
            redirect.addFlashAttribute("success", "Two-factor sign-in is off.");
        } catch (AccountSecurityException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/account/security";
    }

    @PostMapping("/account/security/mfa/recovery-codes")
    public String newRecoveryCodes(@AuthenticationPrincipal MealRelayUserDetails user, @RequestParam(required = false) String code,
                                   Model model, RedirectAttributes redirect) {
        try {
            model.addAttribute("recoveryCodes", mfa.regenerateRecoveryCodes(user.getId(), code));
            model.addAttribute("title", "New recovery codes");
            return "account/recovery-codes";
        } catch (AccountSecurityException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/account/security";
        }
    }
}
