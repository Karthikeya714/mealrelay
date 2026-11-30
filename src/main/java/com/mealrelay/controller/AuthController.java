package com.mealrelay.controller;

import com.mealrelay.dto.RegistrationForm;
import com.mealrelay.entity.Role;
import com.mealrelay.exception.RegistrationValidationException;
import com.mealrelay.entity.User;
import com.mealrelay.service.AccountEmailService;
import com.mealrelay.service.RegistrationService;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;

/**
 * Login and registration pages. Sign-in itself is handled by Spring Security (POST /login).
 * Registration rules live in {@link RegistrationService}; this class only moves data.
 */
@Controller
public class AuthController {

    private final RegistrationService registrationService;
    private final AccountEmailService accountEmailService;

    public AuthController(RegistrationService registrationService, AccountEmailService accountEmailService) {
        this.registrationService = registrationService;
        this.accountEmailService = accountEmailService;
    }

    /** Only these fields may be bound from a request, so nothing else on the form object can be set. */
    @InitBinder("form")
    void restrictBinding(WebDataBinder binder) {
        binder.setAllowedFields("displayName", "email", "password", "confirmPassword", "role",
                "organizationName", "addressLine", "city");
    }

    @ModelAttribute("selectableRoles")
    List<Role> selectableRoles() {
        return List.of(Role.DONOR, Role.RECIPIENT, Role.VOLUNTEER);
    }

    @GetMapping("/login")
    public String login() {
        return "login";
    }

    @GetMapping("/register")
    public String registerForm(Model model) {
        model.addAttribute("form", new RegistrationForm());
        return "register";
    }

    @PostMapping("/register")
    public String register(@ModelAttribute("form") RegistrationForm form, BindingResult bindingResult) {
        if (!bindingResult.hasErrors()) {
            try {
                User created = registrationService.register(form);
                accountEmailService.sendVerification(created.getId(), ServletUriComponentsBuilder.fromCurrentContextPath().toUriString());
                return "redirect:/login?registered";
            } catch (RegistrationValidationException e) {
                e.getErrors().forEach((field, message) -> bindingResult.rejectValue(field, "invalid", message));
            }
        }
        // Never send passwords back to the browser.
        form.setPassword(null);
        form.setConfirmPassword(null);
        return "register";
    }
}
