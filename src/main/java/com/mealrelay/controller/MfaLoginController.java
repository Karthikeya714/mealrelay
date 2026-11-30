package com.mealrelay.controller;

import com.mealrelay.repository.UserRepository;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.security.PreMfaAuthentication;
import com.mealrelay.service.MfaService;
import com.mealrelay.service.MfaService.Result;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The second step of signing in. Only a person who has given the right password (and so holds a
 * {@link PreMfaAuthentication}) can reach it. A correct code completes the sign-in with a fresh session id; wrong codes
 * are counted by {@link MfaService}, which locks the step after a few of them.
 */
@Controller
public class MfaLoginController {

    private final MfaService mfa;
    private final UserRepository users;
    private final SecurityContextRepository contextRepository = new HttpSessionSecurityContextRepository();
    private final SecurityContextHolderStrategy holder = SecurityContextHolder.getContextHolderStrategy();
    private final SavedRequestAwareAuthenticationSuccessHandler successHandler = new SavedRequestAwareAuthenticationSuccessHandler();

    public MfaLoginController(MfaService mfa, UserRepository users) {
        this.mfa = mfa;
        this.users = users;
        successHandler.setDefaultTargetUrl("/dashboard");
    }

    @GetMapping("/login/mfa")
    public String form(Authentication authentication) {
        return authentication instanceof PreMfaAuthentication ? "login-mfa" : "redirect:/login";
    }

    @PostMapping("/login/mfa")
    public String verify(Authentication authentication, @RequestParam(required = false) String code, Model model,
                         HttpServletRequest request, HttpServletResponse response) throws IOException, ServletException {
        if (!(authentication instanceof PreMfaAuthentication pending)) {
            return "redirect:/login";
        }
        Result result = mfa.verifyLogin(pending.getUserId(), code);
        if (result == Result.LOCKED) {
            holder.clearContext();
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
            return "redirect:/login?mfaLocked";
        }
        if (result == Result.WRONG) {
            model.addAttribute("error", "That code is not right. Try the newest code from your authenticator app, or a recovery code.");
            return "login-mfa";
        }
        var user = users.findById(pending.getUserId()).filter(u -> u.isEnabled()).orElse(null);
        if (user == null) {
            holder.clearContext();
            return "redirect:/login?error";
        }
        MealRelayUserDetails details = MealRelayUserDetails.from(user);
        Authentication full = UsernamePasswordAuthenticationToken.authenticated(details, null, details.getAuthorities());
        SecurityContext context = holder.createEmptyContext();
        context.setAuthentication(full);
        holder.setContext(context);
        request.changeSessionId(); // a new session id for the fully signed-in session
        contextRepository.saveContext(context, request, response);
        successHandler.onAuthenticationSuccess(request, response, full);
        return null; // the handler already redirected
    }
}
