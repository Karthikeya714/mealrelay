package com.mealrelay.controller;

import com.mealrelay.exception.AccountSecurityException;
import com.mealrelay.service.AccountEmailService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Pages for people who are not signed in: forgotten password, e-mail verification and "send the verification again".
 * The one-time token is in the address after a "#" (a browser never sends that part to the server), and a script puts it
 * into the form, so it is sent in the request body and is not in access logs. All rules live in
 * {@link AccountEmailService}. Asking for an e-mail always gets the same answer, whether or not the address has an account.
 */
@Controller
public class AccountRecoveryController {

    private final AccountEmailService accounts;

    public AccountRecoveryController(AccountEmailService accounts) {
        this.accounts = accounts;
    }

    private static String requestBase() {
        // only used in development: with a configured public address, e-mail links never use the request
        return ServletUriComponentsBuilder.fromCurrentContextPath().toUriString();
    }

    // ---------- forgotten password ----------

    @GetMapping("/forgot-password")
    public String forgotForm() {
        return "forgot-password";
    }

    @PostMapping("/forgot-password")
    public String forgot(@RequestParam(required = false) String email) {
        accounts.requestPasswordReset(email, requestBase());
        return "redirect:/login?resetRequested";
    }

    @GetMapping("/reset-password")
    public String resetForm() {
        return "reset-password";
    }

    @PostMapping("/reset-password")
    public String reset(@RequestParam(required = false) String token, @RequestParam(required = false) String password,
                        @RequestParam(required = false) String confirmPassword, Model model) {
        try {
            accounts.resetPassword(token, password, confirmPassword);
            return "redirect:/login?reset";
        } catch (AccountSecurityException e) {
            model.addAttribute("error", e.getMessage());
            // the token goes back into the form only if it has the right shape, so nothing else is echoed
            model.addAttribute("token", token != null && token.matches("[A-Za-z0-9_-]{43}") ? token : "");
            return "reset-password";
        }
    }

    // ---------- verifying the address ----------

    @GetMapping("/verify-email")
    public String verifyForm() {
        return "verify-email";
    }

    @PostMapping("/verify-email")
    public String verify(@RequestParam(required = false) String token, Model model) {
        if (accounts.verify(token)) {
            return "redirect:/login?verified";
        }
        model.addAttribute("error", "This link is not valid, was already used or has expired. If you already confirmed your address, "
                + "just sign in. Otherwise ask for a new link below.");
        return "verify-email";
    }

    @PostMapping("/verify-email/resend")
    public String resend(@RequestParam(required = false) String email) {
        accounts.resendVerification(email, requestBase());
        return "redirect:/login?verificationSent";
    }
}
