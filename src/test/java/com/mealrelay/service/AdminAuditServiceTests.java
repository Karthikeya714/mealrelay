package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.TestRoles;
import com.mealrelay.dto.AdminViews.AuditRow;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.exception.InvalidFilterException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.security.access.AccessDeniedException;

/** The audit viewer: filters, paging, escaping, and that only administrators may read it. */
class AdminAuditServiceTests extends NotificationTestBase {

    @Autowired
    private AdminAuditService service;

    private User admin;
    private String tag;

    @BeforeEach
    void setUp() {
        admin = saveUser(Role.ADMIN);
        tag = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }

    private void log(User actor, String action, String type, Long id, String details) {
        auditLogs.saveAndFlush(new AuditLog(actor, action + "_" + tag, type, id, details));
    }

    private Page<AuditRow> search(String action, String type, String actor, boolean adminsOnly, LocalDate from, LocalDate to, int page, int size) {
        auditLogs.flush();
        return TestRoles.as("ADMIN", () -> service.search(admin.getId(), action, type, actor, adminsOnly, from, to, page, size));
    }

    @Test
    void entriesAreListedNewestFirstWithTheActor() {
        User donor = saveUser(Role.DONOR);
        log(donor, "FIRST", "Thing", 1L, "one");
        log(admin, "SECOND", "Thing", 2L, "two");
        log(null, "THIRD", "Thing", 3L, "three");

        Page<AuditRow> page = search(tag, null, null, false, null, null, 0, 10);

        assertThat(page.getContent()).extracting(AuditRow::action).containsExactly("THIRD_" + tag, "SECOND_" + tag, "FIRST_" + tag);
        assertThat(page.getContent()).extracting(AuditRow::actor).containsExactly("system", admin.getEmail(), donor.getEmail());
        assertThat(page.getContent().get(1).actorRole()).isEqualTo(Role.ADMIN);
        assertThat(page.getContent().get(0).actorRole()).isNull();
        assertThat(page.getContent().get(2).details()).isEqualTo("one");
    }

    @Test
    void theActionFilterIsACaseInsensitivePart() {
        log(admin, "USER_SUSPENDED", "User", 1L, null);
        log(admin, "USER_REACTIVATED", "User", 2L, null);

        assertThat(search("suspended_" + tag.toLowerCase(), null, null, false, null, null, 0, 10).getTotalElements()).isEqualTo(1);
        assertThat(search("USER_", null, null, false, null, null, 0, 100).getContent()).extracting(AuditRow::action)
                .contains("USER_SUSPENDED_" + tag, "USER_REACTIVATED_" + tag);
    }

    @Test
    void theEntityTypeMustMatchExactly() {
        log(admin, "A", "Organization", 1L, null);
        log(admin, "B", "Donation", 2L, null);

        assertThat(search(tag, "Organization", null, false, null, null, 0, 10).getContent()).extracting(AuditRow::action).containsExactly("A_" + tag);
        assertThat(search(tag, "Organ", null, false, null, null, 0, 10).getTotalElements()).isZero();
    }

    @Test
    void theActorFilterFindsPeopleAndTheSystem() {
        User donor = saveUser(Role.DONOR);
        log(donor, "BY_DONOR", "Thing", 1L, null);
        log(null, "BY_SYSTEM", "Thing", 2L, null);

        assertThat(search(tag, null, donor.getEmail().substring(0, 8), false, null, null, 0, 10).getContent())
                .extracting(AuditRow::action).containsExactly("BY_DONOR_" + tag);
        assertThat(search(tag, null, "SYSTEM", false, null, null, 0, 10).getContent())
                .extracting(AuditRow::action).containsExactly("BY_SYSTEM_" + tag);
    }

    @Test
    void theAdministratorOnlyFilterKeepsAdministratorActions() {
        User donor = saveUser(Role.DONOR);
        log(donor, "BY_DONOR", "Thing", 1L, null);
        log(admin, "BY_ADMIN", "Thing", 2L, null);
        log(null, "BY_SYSTEM", "Thing", 3L, null);

        assertThat(search(tag, null, null, true, null, null, 0, 10).getContent()).extracting(AuditRow::action).containsExactly("BY_ADMIN_" + tag);
    }

    @Test
    void theDateRangeIncludesTheWholeLastDay() {
        log(admin, "TODAY", "Thing", 1L, null);
        LocalDate today = LocalDate.now(appProperties.timeZone());

        assertThat(search(tag, null, null, false, today, today, 0, 10).getTotalElements()).isEqualTo(1);
        assertThat(search(tag, null, null, false, today.plusDays(1), null, 0, 10).getTotalElements()).isZero();
        assertThat(search(tag, null, null, false, null, today.minusDays(1), 0, 10).getTotalElements()).isZero();
    }

    @Test
    void pagingWorksAndTheSizeIsCapped() {
        for (int i = 0; i < 5; i++) {
            log(admin, "ROW" + i, "Thing", (long) i, null);
        }

        Page<AuditRow> first = search(tag, null, null, false, null, null, 0, 2);
        Page<AuditRow> last = search(tag, null, null, false, null, null, 2, 2);
        Page<AuditRow> huge = search(tag, null, null, false, null, null, -3, 100_000);

        assertThat(first.getTotalElements()).isEqualTo(5);
        assertThat(first.getContent()).hasSize(2);
        assertThat(last.getContent()).hasSize(1);
        assertThat(huge.getSize()).isEqualTo(100);
        assertThat(huge.getNumber()).isZero();
    }

    @Test
    void percentSignsAndUnderscoresAreLiteral() {
        log(admin, "PLAIN", "Thing", 1L, null);

        assertThat(search("%", null, null, false, null, null, 0, 10).getContent()).extracting(AuditRow::action)
                .as("% is not a wildcard").noneMatch(a -> a.equals("PLAIN_" + tag));
        assertThat(search("_", null, null, false, null, null, 0, 100).getContent()).extracting(AuditRow::action)
                .as("_ is not a wildcard, so only actions that contain an underscore match").allMatch(a -> a.contains("_"));
        assertThat(search("'; drop table audit_logs; --", null, null, false, null, null, 0, 10).getTotalElements()).isZero();
        assertThat(auditLogs.count()).isPositive();
    }

    @Test
    void impossibleFiltersAreRefused() {
        LocalDate today = LocalDate.now();

        assertThatThrownBy(() -> search(null, null, null, false, today, today.minusDays(1), 0, 10)).isInstanceOf(InvalidFilterException.class);
        assertThatThrownBy(() -> search("x".repeat(101), null, null, false, null, null, 0, 10)).isInstanceOf(InvalidFilterException.class);
    }

    @Test
    void onlyActiveAdministratorsMayReadTheLog() {
        User donor = saveUser(Role.DONOR);
        User disabledAdmin = saveUser(Role.ADMIN);
        disabledAdmin.setEnabled(false);
        users.saveAndFlush(disabledAdmin);

        for (String role : List.of("DONOR", "RECIPIENT", "VOLUNTEER")) {
            assertThatThrownBy(() -> TestRoles.run(role, () -> service.search(admin.getId(), null, null, null, false, null, null, 0, 10)))
                    .as(role).isInstanceOf(AccessDeniedException.class);
        }
        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> service.search(donor.getId(), null, null, null, false, null, null, 0, 10)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> service.search(disabledAdmin.getId(), null, null, null, false, null, null, 0, 10)))
                .isInstanceOf(AccessDeniedException.class);
    }
}
