package com.mealrelay.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.repository.UserRepository;
import jakarta.servlet.FilterChain;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

/** A suspended or deleted person is signed out on the next request; everyone else, and static files, pass through. */
class AccountStatusFilterTests {

    private final UserRepository users = mock(UserRepository.class);
    private final FilterChain chain = mock(FilterChain.class);
    private final AccountStatusFilter filter = new AccountStatusFilter(users);
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private MockHttpSession session;

    @BeforeEach
    void setUp() {
        request = new MockHttpServletRequest("GET", "/donor/home");
        request.setServletPath("/donor/home");
        session = new MockHttpSession();
        request.setSession(session);
        response = new MockHttpServletResponse();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void signIn(long id) {
        User user = new User("someone@example.test", "hash", "Someone", Role.DONOR);
        ReflectionTestUtils.setField(user, "id", id);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                MealRelayUserDetails.from(user), null, MealRelayUserDetails.from(user).getAuthorities()));
    }

    @Test
    void anActiveAccountPassesThrough() throws Exception {
        signIn(5);
        when(users.findAccountStateById(5L)).thenReturn(Optional.of(new UserRepository.AccountState(true, 0)));

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        assertThat(response.getRedirectedUrl()).isNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
    }

    @Test
    void aSuspendedAccountIsSignedOutAndSentToTheLoginPage() throws Exception {
        signIn(5);
        when(users.findAccountStateById(5L)).thenReturn(Optional.of(new UserRepository.AccountState(false, 0)));

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
        assertThat(response.getRedirectedUrl()).isEqualTo("/login?suspended");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void aPasswordResetSinceTheSessionStartedSignsThePersonOut() throws Exception {
        signIn(5); // the session started with security stamp 0
        when(users.findAccountStateById(5L)).thenReturn(Optional.of(new UserRepository.AccountState(true, 1)));

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
        assertThat(response.getRedirectedUrl()).isEqualTo("/login?suspended");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void aDeletedAccountIsTreatedLikeASuspendedOne() throws Exception {
        signIn(6);
        when(users.findAccountStateById(6L)).thenReturn(Optional.empty());

        filter.doFilter(request, response, chain);

        assertThat(response.getRedirectedUrl()).isEqualTo("/login?suspended");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void visitorsWhoAreNotSignedInAreNotChecked() throws Exception {
        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(users, never()).findAccountStateById(any());
    }

    @Test
    void aSignedInPrincipalOfAnotherKindIsLeftAlone() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("someone", null, java.util.List.of()));

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(users, never()).findAccountStateById(any());
    }

    @Test
    void staticFilesAndTheErrorPageSkipTheDatabaseLookup() throws Exception {
        signIn(5);
        for (String path : new String[]{"/css/mealrelay.css", "/js/bell.js", "/error"}) {
            MockHttpServletRequest asset = new MockHttpServletRequest("GET", path);
            asset.setServletPath(path);
            filter.doFilter(asset, new MockHttpServletResponse(), chain);
        }
        verify(users, never()).findAccountStateById(any());
    }
}
