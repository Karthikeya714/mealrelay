package com.mealrelay.security;

import com.mealrelay.config.AccountSecurityProperties;
import com.mealrelay.repository.UserRepository;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

/**
 * Two layers of authorization: URL rules here (coarse, by role) and @PreAuthorize on sensitive
 * service methods (so the rule still holds if a new controller forgets a URL rule).
 * CSRF protection is on for every state-changing request, including login and logout.
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private static final String CONTENT_SECURITY_POLICY = String.join("; ",
            "default-src 'self'",
            "script-src 'self' https://cdn.jsdelivr.net",
            "style-src 'self' https://cdn.jsdelivr.net",
            "img-src 'self' data: https://*.tile.openstreetmap.org",
            "base-uri 'self'",
            "form-action 'self'",
            "frame-ancestors 'none'");

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** The password check, which also refuses addresses that were never verified. */
    @Bean
    AuthenticationProvider authenticationProvider(ObjectProvider<UserDetailsService> userDetailsService, PasswordEncoder passwordEncoder) {
        // web-only test slices have no user store: then nobody can sign in, which is what they expect
        UserDetailsService users = userDetailsService.getIfAvailable(() -> username -> {
            throw new org.springframework.security.core.userdetails.UsernameNotFoundException("No user store");
        });
        return new MealRelayAuthenticationProvider(users, passwordEncoder);
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectProvider<UserRepository> users,
                                            ObjectProvider<Clock> clock, ObjectProvider<AccountSecurityProperties> account)
            throws Exception {
        Clock theClock = clock.getIfAvailable(Clock::systemUTC);
        Duration pending = Duration.ofMinutes(account.getIfAvailable(() -> new AccountSecurityProperties(24, 30, 60, 5, 15, 10, "", "MealRelay"))
                .mfaPendingMinutes());
        // a suspended person is signed out on their next request (skipped in slices that have no database)
        users.ifAvailable(repository -> http.addFilterAfter(new AccountStatusFilter(repository), AnonymousAuthenticationFilter.class));
        // someone who has given the password but not the code can only reach the code page
        http.addFilterAfter(new MfaPendingFilter(theClock, pending), AnonymousAuthenticationFilter.class);
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/health", "/login", "/register", "/error",
                                "/forgot-password", "/reset-password", "/verify-email", "/verify-email/resend",
                                "/css/**", "/js/**").permitAll()
                        .requestMatchers("/login/mfa").hasAuthority(PreMfaAuthentication.AUTHORITY)
                        .requestMatchers("/admin/**").hasRole("ADMIN")
                        .requestMatchers("/donor/**").hasRole("DONOR")
                        .requestMatchers("/recipient/**").hasRole("RECIPIENT")
                        .requestMatchers("/volunteer/**").hasRole("VOLUNTEER")
                        // complaints and a person's own history are for the people who take part, not administrators
                        .requestMatchers("/complaints/**", "/activity/**").hasAnyRole("DONOR", "RECIPIENT", "VOLUNTEER")
                        .anyRequest().authenticated())
                .formLogin(form -> form
                        .loginPage("/login")
                        .usernameParameter("email")
                        .successHandler(new MfaAwareAuthenticationSuccessHandler(theClock))
                        .failureHandler((request, response, exception) -> response.sendRedirect(request.getContextPath()
                                + (exception instanceof EmailNotVerifiedException ? "/login?unverified" : "/login?error")))
                        .permitAll())
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessUrl("/login?logout")
                        .invalidateHttpSession(true)
                        .deleteCookies("JSESSIONID")
                        .permitAll())
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                        .referrerPolicy(referrer -> referrer.policy(
                                ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN))
                        // location (donor's "use my location") and camera (recipient's QR scanner) only for this site's
                        // own pages; the microphone is not used at all
                        .permissionsPolicyHeader(policy -> policy.policy("geolocation=(self), camera=(self), microphone=()")));
        return http.build();
    }
}
