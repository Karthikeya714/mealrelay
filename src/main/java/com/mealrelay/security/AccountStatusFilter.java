package com.mealrelay.security;

import com.mealrelay.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Signs out a person whose account was suspended (or deleted), or whose password was reset, while they were signed in. The sign-in itself already
 * refuses a suspended account; this closes the gap for an already open session, so a suspension takes effect on the
 * very next request instead of at the end of the session. The account is looked up in the database on every request
 * of a signed-in person (one small query), never taken from the session.
 *
 * <p>This class is created inside the security configuration, not as a bean, so it is part of the security chain
 * only and is not registered a second time as an ordinary servlet filter.
 */
public class AccountStatusFilter extends OncePerRequestFilter {

    private final UserRepository users;

    public AccountStatusFilter(UserRepository users) {
        this.users = users;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        String path = context != null && !context.isEmpty() && uri.startsWith(context) ? uri.substring(context.length()) : uri;
        return path.startsWith("/css/") || path.startsWith("/js/") || path.equals("/error");
    }

    /** Active, and no password reset since this session started. */
    private boolean stillValid(MealRelayUserDetails principal) {
        return users.findAccountStateById(principal.getId())
                .map(state -> state.enabled() && state.securityStamp() == principal.getSecurityStamp())
                .orElse(false);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof MealRelayUserDetails principal
                && !stillValid(principal)) {
            SecurityContextHolder.clearContext();
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
            response.sendRedirect(request.getContextPath() + "/login?suspended");
            return;
        }
        chain.doFilter(request, response);
    }
}
