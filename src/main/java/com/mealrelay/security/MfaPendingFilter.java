package com.mealrelay.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Keeps a person who has given the password but not yet the code away from every page except the code page, sign-out
 * and static files. If they take too long, the half-finished sign-in is dropped and they start again.
 *
 * <p>Created inside the security configuration (not a bean), like {@link AccountStatusFilter}.
 */
public class MfaPendingFilter extends OncePerRequestFilter {

    private final Clock clock;
    private final Duration maxPending;

    public MfaPendingFilter(Clock clock, Duration maxPending) {
        this.clock = clock;
        this.maxPending = maxPending;
    }

    /** The path inside the application (the request URI without the context path), the same in every container. */
    private static String pathOf(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        return context != null && !context.isEmpty() && uri.startsWith(context) ? uri.substring(context.length()) : uri;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = pathOf(request);
        return path.startsWith("/css/") || path.startsWith("/js/") || path.equals("/error") || path.equals("/logout");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof PreMfaAuthentication pending) {
            if (clock.instant().isAfter(pending.getStartedAt().plus(maxPending))) {
                SecurityContextHolder.clearContext();
                HttpSession session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                response.sendRedirect(request.getContextPath() + "/login?mfaExpired");
                return;
            }
            if (!pathOf(request).equals("/login/mfa")) {
                response.sendRedirect(request.getContextPath() + "/login/mfa");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
