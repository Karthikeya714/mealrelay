package com.mealrelay.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

/**
 * After a correct password: a person without two-factor sign-in goes on to the page they wanted (or their home page).
 * A person with it is NOT signed in yet: the session is replaced by a {@link PreMfaAuthentication} and the person is
 * sent to the code page. The page they originally wanted is remembered and used after the code.
 */
public class MfaAwareAuthenticationSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    private final SecurityContextRepository contextRepository = new HttpSessionSecurityContextRepository();
    private final SecurityContextHolderStrategy holder = SecurityContextHolder.getContextHolderStrategy();
    private final Clock clock;

    public MfaAwareAuthenticationSuccessHandler(Clock clock) {
        this.clock = clock;
        setDefaultTargetUrl("/dashboard");
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response, Authentication authentication)
            throws IOException, ServletException {
        if (authentication.getPrincipal() instanceof MealRelayUserDetails details && details.isMfaEnabled()) {
            SecurityContext context = holder.createEmptyContext();
            context.setAuthentication(new PreMfaAuthentication(details.getId(), clock.instant()));
            holder.setContext(context);
            contextRepository.saveContext(context, request, response);
            getRedirectStrategy().sendRedirect(request, response, "/login/mfa");
            return;
        }
        super.onAuthenticationSuccess(request, response, authentication);
    }
}
