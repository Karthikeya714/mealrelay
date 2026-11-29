package com.mealrelay.controller;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import com.mealrelay.security.SecurityConfig;
import com.mealrelay.service.NotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Web slice only: loads the public controllers and the real security rules, no database. */
@WebMvcTest({HomeController.class, HealthController.class})
@Import(SecurityConfig.class)
class WebLayerTests {

    /** The unread-count advice runs on every page, so the slice needs its service (no database here). */
    @MockitoBean
    private NotificationService notificationService;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void landingPageRendersThymeleafTemplateForAnonymousVisitors() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(view().name("index"))
                .andExpect(content().string(containsString("MealRelay")))
                .andExpect(content().string(containsString("/register")));
    }

    @Test
    void healthEndpointIsPublicAndReportsUp() throws Exception {
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.application").value("mealrelay"));
    }

    @Test
    void unknownPathRequiresSignInInsteadOfRevealingWhetherItExists() throws Exception {
        mockMvc.perform(get("/does-not-exist"))
                .andExpect(status().is3xxRedirection());
    }
}
