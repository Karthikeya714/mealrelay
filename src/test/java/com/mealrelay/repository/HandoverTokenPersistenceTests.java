package com.mealrelay.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.HandoverToken;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.PickupAssignment;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.TransportMode;
import com.mealrelay.entity.User;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The database rules behind the delivery QR code: hashed, unique, single-use, one live token per assignment. */
class HandoverTokenPersistenceTests extends PersistenceTestBase {

    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_B = "b".repeat(64);

    @Autowired
    private HandoverTokenRepository tokens;

    private User volunteer;
    private User recipientUser;
    private PickupAssignment assignment;

    @BeforeEach
    void createAssignment() {
        User admin = savedUser(Role.ADMIN);
        User donor = savedUser(Role.DONOR);
        volunteer = savedUser(Role.VOLUNTEER);
        FoodDonation donation = savedAvailableDonation(donor);
        Organization organization = savedVerifiedRecipientOrganization(admin);
        recipientUser = savedRecipientUser(organization);
        DonationReservation reservation = savedReservation(donation, organization, recipientUser);
        assignment = assignments.saveAndFlush(new PickupAssignment(reservation, TransportMode.VOLUNTEER, volunteer));
        assignment.recordPickedUp(now());
        assignment = assignments.saveAndFlush(assignment);
    }

    private HandoverToken token(String hash) {
        return new HandoverToken(assignment, hash, volunteer, now().plus(30, ChronoUnit.MINUTES));
    }

    @Test
    void savesAndLoadsAToken() {
        HandoverToken saved = tokens.saveAndFlush(token(HASH_A));
        em.clear();

        HandoverToken loaded = tokens.findByTokenHash(HASH_A).orElseThrow();

        assertThat(loaded.getId()).isEqualTo(saved.getId());
        assertThat(loaded.getUsedAt()).isNull();
        assertThat(loaded.getRevokedAt()).isNull();
        assertThat(loaded.isExpiredAt(now())).isFalse();
        assertThat(loaded.isExpiredAt(now().plus(31, ChronoUnit.MINUTES))).isTrue();
    }

    @Test
    void aTokenHashIsUnique() {
        tokens.saveAndFlush(token(HASH_A));
        em.clear();
        tokens.revokeLive(assignment.getId(), now());

        assertConstraintViolated("uq_handover_tokens_hash", () -> tokens.saveAndFlush(token(HASH_A)));
    }

    @Test
    void anAssignmentHasAtMostOneLiveToken() {
        tokens.saveAndFlush(token(HASH_A));

        assertConstraintViolated("uq_handover_tokens_one_live", () -> tokens.saveAndFlush(token(HASH_B)));
    }

    @Test
    void revokingTheLiveTokenMakesRoomForANewOne() {
        tokens.saveAndFlush(token(HASH_A));
        em.clear();

        int revoked = tokens.revokeLive(assignment.getId(), now());
        tokens.saveAndFlush(token(HASH_B));

        assertThat(revoked).isEqualTo(1);
        assertThat(tokens.findByTokenHash(HASH_A).orElseThrow().getRevokedAt()).isNotNull();
        assertThat(tokens.findByTokenHash(HASH_B).orElseThrow().getRevokedAt()).isNull();
    }

    @Test
    void aUsedTokenDoesNotBlockANewOne() {
        HandoverToken used = tokens.saveAndFlush(token(HASH_A));
        used.markUsed(recipientUser, now());
        tokens.saveAndFlush(used);

        tokens.saveAndFlush(token(HASH_B));

        assertThat(tokens.findByTokenHash(HASH_A).orElseThrow().getUsedAt()).isNotNull();
    }

    @Test
    void aTokenCannotBeBothUsedAndRevoked() {
        tokens.saveAndFlush(token(HASH_A));
        em.flush();

        assertConstraintViolated("ck_handover_tokens_used_or_revoked", () -> jdbc.update(
                "UPDATE handover_tokens SET used_at = now(), used_by_user_id = ?, revoked_at = now() WHERE token_hash = ?",
                recipientUser.getId(), HASH_A));
    }

    @Test
    void aUsedTokenMustNameWhoUsedIt() {
        tokens.saveAndFlush(token(HASH_A));
        em.flush();

        assertConstraintViolated("ck_handover_tokens_used_by",
                () -> jdbc.update("UPDATE handover_tokens SET used_at = now() WHERE token_hash = ?", HASH_A));
    }

    @Test
    void onlyAFullLengthHashIsAccepted() {
        assertConstraintViolated("ck_handover_tokens_hash_length", () -> jdbc.update(
                "INSERT INTO handover_tokens (assignment_id, token_hash, created_by_user_id, expires_at) "
                        + "VALUES (?, 'plain-token', ?, now())", assignment.getId(), volunteer.getId()));
    }

    @Test
    void anAssignmentRemembersWhoClosedIt() {
        assignment.recordClosed(AssignmentStatus.CANCELLED, now(), "withdrew", recipientUser);
        assignments.saveAndFlush(assignment);
        em.clear();

        PickupAssignment loaded = assignments.findById(assignment.getId()).orElseThrow();

        assertThat(loaded.getClosedBy().getId()).isEqualTo(recipientUser.getId());
        assertThat(loaded.getClosedReason()).isEqualTo("withdrew");
    }
}
