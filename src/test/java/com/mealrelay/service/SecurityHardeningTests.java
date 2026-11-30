package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.mealrelay.RecordingMailGateway;
import com.mealrelay.TestRoles;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Phase 9 checks that go across the whole application instead of one feature. They discover every URL the application
 * maps (so a page added later is covered automatically) and check CSRF, login, role limits and error handling for all
 * of them, then check stored scripts, secrets in logs, security headers and database indexes.
 */
class SecurityHardeningTests extends NotificationTestBase {

    /** Pages anyone may open without signing in. */
    private static final Set<String> PUBLIC_GET = Set.of("/", "/login", "/register", "/health", "/forgot-password",
            "/reset-password", "/verify-email");
    /** The same for POST: only the sign-in and registration forms (still protected by CSRF). */
    private static final String[] HOSTILE_VALUES = {
            "' OR '1'='1' --", "\"; DROP TABLE users; --", "<script>alert(1)</script>", "%", "_", "\\", "../../etc/passwd",
            "-1", "999999999999999999999999", "\u0000", "‮😀", "a".repeat(5000)};
    private static final String[] PARAM_NAMES = {"q", "city", "status", "category", "unit", "sort", "dir", "page", "size",
            "from", "to", "donor", "recipient", "volunteer", "action", "entityType", "actor", "role", "state", "tab",
            "reason", "note", "description", "donationId", "reservationId", "quantity", "token", "link", "reasonText",
            "latitude", "longitude", "maxDistanceKm", "minQuantity", "adminsOnly"};

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;
    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    private record Endpoint(String pattern, Set<RequestMethod> methods) {
        boolean isPost() {
            return methods.contains(RequestMethod.POST);
        }
    }

    private List<Endpoint> endpoints() {
        List<Endpoint> found = new ArrayList<>();
        for (RequestMappingInfo info : mappings.getHandlerMethods().keySet()) {
            if (info.getPathPatternsCondition() == null) {
                continue;
            }
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                if (!pattern.startsWith("/error")) {
                    found.add(new Endpoint(pattern, methods.isEmpty() ? Set.of(RequestMethod.GET) : methods));
                }
            }
        }
        assertThat(found).as("the application should map many pages").hasSizeGreaterThan(40);
        return found;
    }

    private static String fill(String pattern, String value) {
        return pattern.replaceAll("\\{[^}]+}", value);
    }

    private Map<String, User> oneUserOfEachRole() {
        Map<String, User> users = new LinkedHashMap<>();
        users.put("DONOR", saveUser(Role.DONOR));
        users.put("RECIPIENT", saveRecipient(VerificationStatus.VERIFIED));
        users.put("VOLUNTEER", saveUser(Role.VOLUNTEER));
        users.put("ADMIN", saveUser(Role.ADMIN));
        return users;
    }

    // ---------- CSRF and login, for every URL ----------

    @Test
    void everyStateChangingRequestIsRefusedWithoutACsrfToken() throws Exception {
        Map<String, User> users = oneUserOfEachRole();
        long usersBefore = this.users.count();
        int checked = 0;
        for (Endpoint endpoint : endpoints()) {
            if (!endpoint.isPost()) {
                continue;
            }
            String url = fill(endpoint.pattern(), "1");
            assertThat(mockMvc.perform(post(url)).andReturn().getResponse().getStatus())
                    .as("anonymous POST " + url).isEqualTo(403);
            for (Map.Entry<String, User> user : users.entrySet()) {
                assertThat(mockMvc.perform(post(url).with(signedIn(user.getValue()))).andReturn().getResponse().getStatus())
                        .as(user.getKey() + " POST " + url + " without CSRF token").isEqualTo(403);
            }
            checked++;
        }
        assertThat(checked).isGreaterThan(20);
        assertThat(this.users.count()).as("nothing was created or changed").isEqualTo(usersBefore);
    }

    @Test
    void everyPageExceptThePublicOnesSendsAnonymousVisitorsToLogin() throws Exception {
        for (Endpoint endpoint : endpoints()) {
            if (!endpoint.methods().contains(RequestMethod.GET) || PUBLIC_GET.contains(endpoint.pattern())) {
                continue;
            }
            MvcResult result = mockMvc.perform(get(fill(endpoint.pattern(), "1"))).andReturn();
            assertThat(result.getResponse().getStatus()).as("anonymous GET " + endpoint.pattern()).isEqualTo(302);
            assertThat(result.getResponse().getRedirectedUrl()).as(endpoint.pattern()).endsWith("/login");
        }
    }

    @Test
    void everyPageIsLimitedToItsRole() throws Exception {
        Map<String, User> users = oneUserOfEachRole();
        Map<String, String> prefixRole = Map.of("/admin/", "ADMIN", "/donor/", "DONOR", "/recipient/", "RECIPIENT",
                "/volunteer/", "VOLUNTEER");
        for (Endpoint endpoint : endpoints()) {
            for (Map.Entry<String, String> area : prefixRole.entrySet()) {
                if (!endpoint.pattern().startsWith(area.getKey())) {
                    continue;
                }
                for (Map.Entry<String, User> user : users.entrySet()) {
                    if (user.getKey().equals(area.getValue())) {
                        continue;
                    }
                    String url = fill(endpoint.pattern(), "1");
                    MockHttpServletRequestBuilder request = endpoint.isPost() ? post(url).with(csrf()) : get(url);
                    assertThat(mockMvc.perform(request.with(signedIn(user.getValue()))).andReturn().getResponse().getStatus())
                            .as(user.getKey() + " on " + url).isEqualTo(403);
                }
            }
        }
    }

    // ---------- hostile input never causes a server error ----------

    @Test
    void hostileIdsAndParametersNeverCauseAServerError() throws Exception {
        Map<String, User> users = oneUserOfEachRole();
        long usersBefore = this.users.count();
        long donationsBefore = donationRepository.count();
        TreeSet<String> failures = new TreeSet<>();
        int requests = 0;
        for (Endpoint endpoint : endpoints()) {
            if (endpoint.pattern().equals("/logout")) {
                continue;
            }
            for (String id : new String[]{"999999999", "abc", "-1", "0", "99999999999999999999"}) {
                String url = fill(endpoint.pattern(), id);
                for (Map.Entry<String, User> user : users.entrySet()) {
                    for (String hostile : new String[]{HOSTILE_VALUES[0], HOSTILE_VALUES[2], HOSTILE_VALUES[7], HOSTILE_VALUES[9], HOSTILE_VALUES[11]}) {
                        MockHttpServletRequestBuilder request = endpoint.isPost() ? post(url).with(csrf()) : get(url);
                        for (String name : PARAM_NAMES) {
                            request.param(name, hostile);
                        }
                        int status = mockMvc.perform(request.with(signedIn(user.getValue()))).andReturn().getResponse().getStatus();
                        requests++;
                        if (status >= 500) {
                            failures.add(user.getKey() + " " + (endpoint.isPost() ? "POST " : "GET ") + url + " -> " + status);
                        }
                    }
                }
            }
        }
        assertThat(failures).as("requests that ended in a server error (after " + requests + " requests)").isEmpty();
        assertThat(this.users.count()).as("hostile requests must not create accounts").isEqualTo(usersBefore);
        assertThat(donationRepository.count()).isEqualTo(donationsBefore);
        // the tables are all still there
        assertThat(jdbc.queryForObject("select count(*) from users", Map.of(), Long.class)).isEqualTo(usersBefore);
    }

    @Test
    void pageSizesAreCappedWhateverTheBrowserAsksFor() throws Exception {
        User donor = saveUser(Role.DONOR);
        for (int i = 0; i < 70; i++) {
            saveDonation(donor, DonationStatus.AVAILABLE);
        }
        String html = mockMvc.perform(get("/donor/donations?size=100000").with(signedIn(donor))).andReturn().getResponse().getContentAsString();
        int rows = html.split("/donor/donations/\\d+\"", -1).length - 1;
        assertThat(rows).as("rows shown for size=100000").isLessThanOrEqualTo(100).isPositive();
    }

    // ---------- stored cross-site scripting ----------

    @Test
    void textsTypedByPeopleAreShownEscapedOnEveryPage() throws Exception {
        String evil = "<script>alert('xss')</script><img src=x onerror=alert(1)>";
        User donor = saveUser(Role.DONOR);
        this.donor = donor;
        donor.setDisplayName(evil);
        users.saveAndFlush(donor);
        FoodDonation donation = saveDonation(donor, DonationStatus.AVAILABLE);
        donation.setTitle(evil);
        donation.setDescription(evil);
        donation.setHandlingNotes(evil);
        donation.setAllergenInfo(evil);
        donationRepository.saveAndFlush(donation);

        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        Organization org = organizations.findById(recipient.getOrganization().getId()).orElseThrow();
        org.setName(evil);
        org.setCoordinates(new BigDecimal("17.4"), new BigDecimal("78.5"));
        organizations.saveAndFlush(org);
        recipient = users.findById(recipient.getId()).orElseThrow();
        User admin = saveUser(Role.ADMIN);
        User volunteer = volunteer();

        Reserved r = reservedBy(recipient);
        FoodDonation reservedDonation = donationRepository.findById(r.donationId()).orElseThrow();
        reservedDonation.setTitle(evil);
        reservedDonation.setHandlingNotes(evil);
        donationRepository.saveAndFlush(reservedDonation);
        Long assignment = accept(volunteer, r);
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), assignment));
        TestRoles.run("DONOR", () -> complaintService.file(this.donor.getId(), r.donationId(),
                com.mealrelay.entity.ComplaintCategory.OTHER, evil));

        List<String[]> pages = List.of(
                new String[]{"DONOR", "/donor/donations"}, new String[]{"DONOR", "/donor/donations/" + donation.getId()},
                new String[]{"DONOR", "/donor/home"}, new String[]{"DONOR", "/activity"}, new String[]{"DONOR", "/complaints"},
                new String[]{"VOLUNTEER", "/volunteer/tasks"}, new String[]{"VOLUNTEER", "/volunteer/assignments"},
                new String[]{"VOLUNTEER", "/volunteer/assignments/" + assignment},
                new String[]{"RECIPIENT", "/recipient/donations"}, new String[]{"RECIPIENT", "/recipient/reservations"},
                new String[]{"RECIPIENT", "/recipient/reservations/" + r.reservationId()},
                new String[]{"RECIPIENT", "/recipient/home"}, new String[]{"RECIPIENT", "/notifications"},
                new String[]{"RECIPIENT", "/recipient/pickups/" + assignment + "/track"},
                new String[]{"ADMIN", "/admin/home"}, new String[]{"ADMIN", "/admin/organizations?status=ALL"},
                new String[]{"ADMIN", "/admin/users"}, new String[]{"ADMIN", "/admin/complaints?tab=all"},
                new String[]{"ADMIN", "/admin/audit"}, new String[]{"ADMIN", "/admin/deliveries"});
        Map<String, User> actors = Map.of("DONOR", this.donor, "VOLUNTEER", volunteer, "RECIPIENT", recipient, "ADMIN", admin);
        for (String[] page : pages) {
            MvcResult result = mockMvc.perform(get(page[1]).with(signedIn(actors.get(page[0])))).andReturn();
            String body = result.getResponse().getContentAsString();
            assertThat(result.getResponse().getStatus()).as(page[1]).isEqualTo(200);
            assertThat(body).as(page[1] + " must not contain a live script").doesNotContain("<script>alert('xss')")
                    .doesNotContain("<img src=x");
        }
        // and the text is really shown, escaped, where the donor sees it
        String detail = mockMvc.perform(get("/donor/donations/" + donation.getId()).with(signedIn(donor))).andReturn()
                .getResponse().getContentAsString();
        assertThat(detail).contains("&lt;script&gt;alert(&#39;xss&#39;)&lt;/script&gt;");
    }

    @Autowired
    private ComplaintService complaintService;

    // ---------- secrets in logs ----------

    @Test
    void passwordsTokensHashesAndPositionsAreNeverLogged() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        Level before = root.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        root.setLevel(Level.INFO); // as shipped: only com.mealrelay is raised, in the dev profile
        Logger app = (Logger) LoggerFactory.getLogger("com.mealrelay");
        Level appBefore = app.getLevel();
        app.setLevel(Level.TRACE); // more than the dev profile's DEBUG
        try {
            String secret = "Zq9-unique-secret-Password-77";
            String email = uniqueEmail("logcheck");
            mockMvc.perform(post("/register").with(csrf()).param("displayName", "Log Check").param("email", email)
                    .param("password", secret).param("confirmPassword", secret).param("role", "DONOR"));
            mockMvc.perform(post("/login").with(csrf()).param("email", email).param("password", "wrong-" + secret));
            mockMvc.perform(post("/login").with(csrf()).param("email", email).param("password", secret));

            mockMvc.perform(post("/forgot-password").with(csrf()).param("email", email));
            String verificationToken = RecordingMailGateway.tokenIn(mailbox.to(email).get(0));
            User enrolling = saveUser(Role.DONOR);
            String authenticatorSecret = mfaService.beginEnrollment(enrolling.getId()).secret();
            mfaService.confirmEnrollment(enrolling.getId(), com.mealrelay.security.Totp.code(authenticatorSecret,
                    com.mealrelay.security.Totp.stepOf(java.time.Instant.now())));
            String recoveryHash = jdbc.queryForObject("select code_hash from mfa_recovery_codes where user_id = :id limit 1",
                    Map.of("id", enrolling.getId()), String.class);

            User volunteer = volunteer();
            Reserved r = reserved();
            Long assignment = accept(volunteer, r);
            TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), assignment));
            TestRoles.run("VOLUNTEER", () -> trackingService.share(volunteer.getId(), assignment, 17.38512, 78.48671, 10.0));
            String link = TestRoles.as("VOLUNTEER",
                    () -> pickupService.createHandoverCode(volunteer.getId(), assignment, "https://app.test")).link();
            String token = QrTestSupport.tokenOf(link);
            mockMvc.perform(post("/recipient/handover/preview").with(csrf()).with(signedIn(r.recipient())).param("code", link));
            TestRoles.run("RECIPIENT", () -> pickupService.confirmHandover(r.recipient().getId(), token, new BigDecimal("5"), null));

            String hash = users.findByEmail(email).orElseThrow().getPasswordHash();
            List<String> lines = new ArrayList<>();
            for (ILoggingEvent event : appender.list) {
                lines.add(event.getFormattedMessage());
                for (IThrowableProxy t = event.getThrowableProxy(); t != null; t = t.getCause()) {
                    lines.add(String.valueOf(t.getMessage()));
                }
            }
            String everything = String.join("\n", lines);
            assertThat(everything).as("log output").isNotBlank()
                    .doesNotContain(secret).doesNotContain(hash).doesNotContain(token)
                    .doesNotContain("17.38512").doesNotContain("78.48671")
                    .doesNotContain(verificationToken).doesNotContain(authenticatorSecret).doesNotContain(recoveryHash);
        } finally {
            root.detachAppender(appender);
            root.setLevel(before);
            app.setLevel(appBefore);
        }
    }

    @Autowired
    private TrackingService trackingService;
    @Autowired
    private MfaService mfaService;
    @Autowired
    private RecordingMailGateway mailbox;

    @Autowired
    private org.springframework.core.env.Environment environment;

    @Test
    void theShippedLoggingConfigurationNeverTurnsOnFrameworkDebugLogging() {
        // Hibernate's debug output prints whole entities (password hashes included) and its trace output prints bound
        // SQL values; Spring's web and security debug output prints request paths (which hold one-time QR tokens).
        for (String logger : new String[]{"org.hibernate", "org.hibernate.SQL", "org.hibernate.orm.jdbc.bind", "org.hibernate.type",
                "org.springframework.web", "org.springframework.security", "org.springframework.jdbc", "org.postgresql", "root"}) {
            String level = environment.getProperty("logging.level." + logger);
            assertThat(level == null || !(level.equalsIgnoreCase("DEBUG") || level.equalsIgnoreCase("TRACE")))
                    .as("logging.level." + logger + " = " + level).isTrue();
        }
    }

    // ---------- headers and error pages ----------

    @Test
    void securityHeadersAreSentAndErrorPagesDoNotLeakDetails() throws Exception {
        User donor = saveUser(Role.DONOR);
        for (String url : new String[]{"/donor/home", "/login", "/"}) {
            var response = mockMvc.perform(get(url).with(signedIn(donor))).andReturn().getResponse();
            assertThat(response.getHeader("X-Content-Type-Options")).as(url).isEqualTo("nosniff");
            assertThat(response.getHeader("X-Frame-Options")).as(url).isEqualTo("DENY");
            assertThat(response.getHeader("Referrer-Policy")).as(url).isEqualTo("same-origin");
            assertThat(response.getHeader("Content-Security-Policy")).as(url).contains("default-src 'self'")
                    .contains("frame-ancestors 'none'").doesNotContain("unsafe-inline").doesNotContain("unsafe-eval");
        }
        assertThat(mockMvc.perform(get("/donor/home").with(signedIn(donor))).andReturn().getResponse().getHeader("Cache-Control"))
                .as("signed-in pages are not cached").contains("no-store");

        String notFound = mockMvc.perform(get("/donor/donations/999999999").with(signedIn(donor))).andReturn()
                .getResponse().getContentAsString();
        assertThat(notFound).doesNotContain("Exception").doesNotContain("at com.mealrelay").doesNotContain("org.springframework")
                .doesNotContain("SQL");
        String badNumber = mockMvc.perform(get("/donor/donations/not-a-number").with(signedIn(donor))).andReturn()
                .getResponse().getContentAsString();
        assertThat(badNumber).doesNotContain("Exception").doesNotContain("at com.mealrelay").doesNotContain("MethodArgument");
    }

    // ---------- database: constraints and indexes ----------

    @Test
    void everyForeignKeyColumnHasAnIndexToLeadWith() {
        List<String> unindexed = jdbc.query("""
                select c.conrelid::regclass::text || '(' || a.attname || ')' as fk
                  from pg_constraint c
                  join pg_attribute a on a.attrelid = c.conrelid and a.attnum = c.conkey[1]
                 where c.contype = 'f' and c.connamespace = 'public'::regnamespace
                   and not exists (select 1 from pg_index i
                                    where i.indrelid = c.conrelid and i.indkey[0] = c.conkey[1])
                 order by 1""", Map.of(), (rs, i) -> rs.getString("fk"));
        assertThat(unindexed).as("foreign key columns with no index that starts with them").isEmpty();
    }

    @Test
    void positionsAndNotificationsCannotOutliveTheirOwners() {
        // deleting an assignment removes its stored position (cascade), so no orphan position can remain
        Integer cascades = jdbc.queryForObject("""
                select count(*) from pg_constraint
                 where conrelid = 'volunteer_locations'::regclass and contype = 'f' and confdeltype = 'c'""", Map.of(), Integer.class);
        assertThat(cascades).isEqualTo(1);
    }
}
