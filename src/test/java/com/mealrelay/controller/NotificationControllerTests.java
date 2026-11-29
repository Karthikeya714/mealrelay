package com.mealrelay.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.repository.NotificationRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class NotificationControllerTests extends IntegrationTestBase {

    @Autowired
    private NotificationRepository notifications;

    private Notification make(User user, NotificationType type, String title, String message, String link) {
        Notification n = new Notification(user, type, title, message);
        n.setLinkPath(link);
        return notifications.saveAndFlush(n);
    }

    @Test
    void everyRoleCanOpenItsOwnNotificationCenter() throws Exception {
        for (Role role : Role.values()) {
            User user = role == Role.RECIPIENT ? saveRecipient(com.mealrelay.entity.VerificationStatus.VERIFIED) : saveUser(role);
            mockMvc.perform(get("/notifications").with(signedIn(user)))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("No notifications yet")));
        }
    }

    @Test
    void visitorsMustSignInFirst() throws Exception {
        mockMvc.perform(get("/notifications")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));
        mockMvc.perform(post("/notifications/read-all").with(csrf())).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));
    }

    @Test
    void theListShowsOnlyMyNotificationsNewestFirstWithLinks() throws Exception {
        User me = saveUser(Role.DONOR);
        User other = saveUser(Role.DONOR);
        make(me, NotificationType.DONATION_RESERVED, "First title", "First message", "/donor/donations/1");
        make(me, NotificationType.DONATION_DELIVERED, "Second title", "Second message", null);
        make(other, NotificationType.DONATION_RESERVED, "Someone else's title", "Private", "/donor/donations/9");

        String page = mockMvc.perform(get("/notifications").with(signedIn(me)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Someone else's title"))))
                .andExpect(content().string(containsString("href=\"/donor/donations/1\"")))
                .andReturn().getResponse().getContentAsString();

        assertThat(page.indexOf("Second title")).isLessThan(page.indexOf("First title"));
    }

    @Test
    void unreadOnesAreMarkedAndTheNavigationShowsTheCount() throws Exception {
        User me = saveUser(Role.DONOR);
        make(me, NotificationType.DONATION_RESERVED, "A", "a", null);
        make(me, NotificationType.DONATION_RESERVED, "B", "b", null);
        Notification read = make(me, NotificationType.DONATION_RESERVED, "C", "c", null);
        read.markRead(java.time.Instant.now());
        notifications.saveAndFlush(read);

        mockMvc.perform(get("/notifications").with(signedIn(me)))
                .andExpect(content().string(containsString("<strong>2</strong> unread")))
                .andExpect(content().string(containsString("Mark all as read")))
                .andExpect(content().string(containsString("class=\"mr-badge\"")));
        // the badge is on every page, not only on the notification page
        mockMvc.perform(get("/donor/home").with(signedIn(me)))
                .andExpect(content().string(containsString("class=\"mr-badge\"")));
    }

    @Test
    void noBadgeWhenThereIsNothingUnread() throws Exception {
        User me = saveUser(Role.DONOR);

        mockMvc.perform(get("/donor/home").with(signedIn(me)))
                .andExpect(content().string(not(containsString("class=\"mr-badge\""))));
        mockMvc.perform(get("/"))
                .andExpect(content().string(not(containsString("class=\"mr-badge\""))));
    }

    // ---------- the bell ----------

    @Test
    void theBellIsOutsideTheCollapsibleMenuSoItIsAlwaysVisible() throws Exception {
        User me = saveUser(Role.DONOR);

        String page = mockMvc.perform(get("/donor/home").with(signedIn(me)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        int bell = page.indexOf("data-bell");
        int menu = page.indexOf("id=\"mainNav\"");
        assertThat(bell).as("the bell is in the page").isPositive();
        assertThat(bell).as("and comes before the collapsible menu, not inside it").isLessThan(menu);
        assertThat(page).contains("href=\"/notifications\"").contains("/js/bell.js");
        assertThat(page.split("data-bell>", -1).length + page.split("data-bell ", -1).length).isGreaterThan(1);
    }

    @Test
    void theBellIsOnEveryRolesPagesAndNotForVisitors() throws Exception {
        for (Role role : Role.values()) {
            User user = role == Role.RECIPIENT ? saveRecipient(com.mealrelay.entity.VerificationStatus.VERIFIED) : saveUser(role);
            String home = switch (role) {
                case DONOR -> "/donor/home";
                case RECIPIENT -> "/recipient/home";
                case VOLUNTEER -> "/volunteer/home";
                case ADMIN -> "/admin/home";
            };
            mockMvc.perform(get(home).with(signedIn(user)))
                    .andExpect(content().string(containsString("data-bell")))
                    .andExpect(content().string(containsString("data-bell-badge")));
        }
        mockMvc.perform(get("/login")).andExpect(content().string(not(containsString("data-bell"))));
        mockMvc.perform(get("/")).andExpect(content().string(not(containsString("data-bell"))));
    }

    @Test
    void theBadgeIsHiddenAtZeroAndVisibleWithTheCountAndAccessibleLabel() throws Exception {
        User me = saveUser(Role.DONOR);
        mockMvc.perform(get("/donor/home").with(signedIn(me)))
                .andExpect(content().string(containsString("mr-badge d-none")))
                .andExpect(content().string(containsString("aria-label=\"Notifications\"")));

        make(me, NotificationType.DONATION_RESERVED, "A", "a", null);
        make(me, NotificationType.DONATION_RESERVED, "B", "b", null);

        mockMvc.perform(get("/donor/home").with(signedIn(me)))
                .andExpect(content().string(not(containsString("mr-badge d-none"))))
                .andExpect(content().string(containsString("aria-label=\"Notifications, 2 unread\"")))
                .andExpect(content().string(containsString("data-bell-badge")));
    }

    @Test
    void aHugeCountIsShownAs99Plus() throws Exception {
        User me = saveUser(Role.DONOR);
        for (int i = 0; i < 101; i++) {
            notifications.save(new Notification(me, NotificationType.DONATION_RESERVED, "n" + i, "m"));
        }
        notifications.flush();

        mockMvc.perform(get("/donor/home").with(signedIn(me))).andExpect(content().string(containsString(">99+<")));
    }

    @Test
    void theCountEndpointAnswersWithOnlyTheCallersOwnNumber() throws Exception {
        User me = saveUser(Role.DONOR);
        User other = saveUser(Role.VOLUNTEER);
        make(me, NotificationType.DONATION_RESERVED, "A", "a", null);
        make(me, NotificationType.DONATION_RESERVED, "B", "b", null);
        make(other, NotificationType.PICKUP_ASSIGNED, "C", "c", null);
        Notification read = make(me, NotificationType.DONATION_RESERVED, "D", "d", null);
        read.markRead(java.time.Instant.now());
        notifications.saveAndFlush(read);

        mockMvc.perform(get("/notifications/unread-count").with(signedIn(me)))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().json("{\"count\":2}"));
        mockMvc.perform(get("/notifications/unread-count").with(signedIn(other)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().json("{\"count\":1}"));
        mockMvc.perform(get("/notifications/unread-count").param("userId", other.getId().toString()).with(signedIn(me)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().json("{\"count\":2}"));
    }

    @Test
    void theCountEndpointNeedsSignInAndOnlyAcceptsGet() throws Exception {
        User me = saveUser(Role.DONOR);

        mockMvc.perform(get("/notifications/unread-count")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));
        mockMvc.perform(post("/notifications/unread-count").with(csrf()).with(signedIn(me)))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void theBellScriptIsServed() throws Exception {
        mockMvc.perform(get("/js/bell.js")).andExpect(status().isOk());
    }

    @Test
    void markingOneAsReadChangesOnlyThatOne() throws Exception {
        User me = saveUser(Role.DONOR);
        Notification first = make(me, NotificationType.DONATION_RESERVED, "A", "a", null);
        Notification second = make(me, NotificationType.DONATION_RESERVED, "B", "b", null);

        mockMvc.perform(post("/notifications/{id}/read", first.getId()).with(csrf()).with(signedIn(me)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/notifications?page=0"));

        assertThat(notifications.findById(first.getId()).orElseThrow().getReadAt()).isNotNull();
        assertThat(notifications.findById(second.getId()).orElseThrow().getReadAt()).isNull();
        mockMvc.perform(post("/notifications/{id}/read", first.getId()).with(csrf()).with(signedIn(me)))
                .andExpect(status().is3xxRedirection()); // marking again is harmless
    }

    @Test
    void markAllReadClearsEverythingAndSaysHowMany() throws Exception {
        User me = saveUser(Role.DONOR);
        User other = saveUser(Role.DONOR);
        make(me, NotificationType.DONATION_RESERVED, "A", "a", null);
        make(me, NotificationType.DONATION_RESERVED, "B", "b", null);
        Notification others = make(other, NotificationType.DONATION_RESERVED, "Theirs", "t", null);

        mockMvc.perform(post("/notifications/read-all").with(csrf()).with(signedIn(me)))
                .andExpect(redirectedUrl("/notifications"))
                .andExpect(flash().attribute("success", "2 notification(s) marked as read."));

        assertThat(notifications.countByRecipientIdAndReadAtIsNull(me.getId())).isZero();
        assertThat(notifications.findById(others.getId()).orElseThrow().getReadAt()).as("someone else's is untouched").isNull();
        mockMvc.perform(post("/notifications/read-all").with(csrf()).with(signedIn(me)))
                .andExpect(flash().attribute("success", "You have no unread notifications."));
    }

    @Test
    void nobodyCanReadOrMarkSomeoneElsesNotification() throws Exception {
        User me = saveUser(Role.DONOR);
        User other = saveUser(Role.VOLUNTEER);
        Notification theirs = make(other, NotificationType.PICKUP_ASSIGNED, "Theirs", "t", null);

        mockMvc.perform(post("/notifications/{id}/read", theirs.getId()).with(csrf()).with(signedIn(me)))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/notifications/{id}/read", 999_999_999L).with(csrf()).with(signedIn(me)))
                .andExpect(status().isNotFound());

        assertThat(notifications.findById(theirs.getId()).orElseThrow().getReadAt()).isNull();
    }

    @Test
    void changingNotificationsNeedsACsrfTokenAndAPost() throws Exception {
        User me = saveUser(Role.DONOR);
        Notification n = make(me, NotificationType.DONATION_RESERVED, "A", "a", null);

        mockMvc.perform(post("/notifications/{id}/read", n.getId()).with(signedIn(me))).andExpect(status().isForbidden());
        mockMvc.perform(post("/notifications/read-all").with(signedIn(me))).andExpect(status().isForbidden());
        mockMvc.perform(get("/notifications/{id}/read", n.getId()).with(signedIn(me))).andExpect(status().isMethodNotAllowed());
        mockMvc.perform(get("/notifications/read-all").with(signedIn(me))).andExpect(status().isMethodNotAllowed());
        assertThat(notifications.findById(n.getId()).orElseThrow().getReadAt()).isNull();
    }

    @Test
    void textIsEscapedAndALinkCannotLeaveTheSite() throws Exception {
        User me = saveUser(Role.DONOR);
        make(me, NotificationType.DONATION_RESERVED, "<script>alert(1)</script>", "<img src=x onerror=alert(2)>", "/donor/home");

        mockMvc.perform(get("/notifications").with(signedIn(me)))
                .andExpect(content().string(not(containsString("<script>alert(1)"))))
                .andExpect(content().string(not(containsString("<img src=x"))))
                .andExpect(content().string(containsString("&lt;script&gt;alert(1)")));
    }

    @Test
    void longListsArePaged() throws Exception {
        User me = saveUser(Role.DONOR);
        for (int i = 0; i < 25; i++) {
            make(me, NotificationType.DONATION_RESERVED, "Item " + i, "m", null);
        }

        mockMvc.perform(get("/notifications").param("size", "10").with(signedIn(me)))
                .andExpect(content().string(containsString("Older")))
                .andExpect(content().string(not(containsString("Newer"))));
        mockMvc.perform(get("/notifications").param("size", "10").param("page", "2").with(signedIn(me)))
                .andExpect(content().string(containsString("Newer")))
                .andExpect(content().string(not(containsString("Older"))));
        mockMvc.perform(get("/notifications").param("size", "9999").param("page", "-4").with(signedIn(me)))
                .andExpect(status().isOk());
        List<Notification> all = notifications.findAll();
        assertThat(all.size()).isGreaterThanOrEqualTo(25);
    }
}
