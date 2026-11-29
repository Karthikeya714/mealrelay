package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.dto.DonationForm;
import com.mealrelay.dto.DonationSearchCriteria;
import com.mealrelay.dto.DonationSort;
import com.mealrelay.dto.DonationView;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.exception.DonationValidationException;
import com.mealrelay.exception.InvalidDonationStateException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.service.geo.Geocoder;
import com.mealrelay.service.matching.Coordinates;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Donation rules: validation, ownership, allowed states, filtering. The session role is DONOR unless a test says otherwise. */
@WithMockUser(roles = "DONOR")
class DonationServiceTests extends IntegrationTestBase {

    private static final Set<DonationStatus> NOT_EDITABLE = EnumSet.of(DonationStatus.RESERVED,
            DonationStatus.PICKED_UP, DonationStatus.COMPLETED, DonationStatus.EXPIRED, DonationStatus.CANCELLED,
            DonationStatus.REJECTED);

    @Autowired
    private DonationService service;

    @MockitoBean
    private Geocoder geocoder;

    private Map<String, String> errorsOf(User donor, DonationForm form) {
        return org.junit.jupiter.api.Assertions.assertThrows(DonationValidationException.class,
                () -> service.create(donor.getId(), form)).getErrors();
    }

    private FoodDonation reload(Long id) {
        donationRepository.flush();
        return donationRepository.findById(id).orElseThrow();
    }

    // ---------- create ----------

    @Test
    void createSavesDraftOwnedByTheDonorWithTheirOrganization() {
        User donor = saveUser(Role.DONOR);

        DonationView view = service.create(donor.getId(), validDonationForm());

        FoodDonation saved = reload(view.id());
        assertThat(saved.getStatus()).isEqualTo(DonationStatus.DRAFT);
        assertThat(saved.getDonor().getId()).isEqualTo(donor.getId());
        assertThat(saved.getQuantity()).isEqualByComparingTo("12.5");
        assertThat(view.status()).isEqualTo(DonationStatus.DRAFT);
        assertThat(view.editable()).isTrue();
        assertThat(view.publishable()).isTrue();
    }

    @Test
    void createWritesAnAuditEntryWithTheActor() {
        User donor = saveUser(Role.DONOR);

        DonationView view = service.create(donor.getId(), validDonationForm());

        List<AuditLog> trail = auditLogs.findByEntityTypeAndEntityIdOrderByOccurredAtAsc("FoodDonation", view.id());
        assertThat(trail).extracting(AuditLog::getAction).containsExactly("DONATION_CREATED");
        assertThat(trail.get(0).getActor().getId()).isEqualTo(donor.getId());
    }

    @Test
    void timesTypedInTheAppZoneAreStoredAsTheCorrectInstants() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();

        FoodDonation saved = reload(service.create(donor.getId(), form).id());

        assertThat(saved.getPickupDeadline()).isEqualTo(form.getPickupDeadline().atZone(zone()).toInstant());
        assertThat(saved.getPreparedAt()).isEqualTo(form.getPreparedAt().atZone(zone()).toInstant());
    }

    @Test
    void textIsTrimmedAndBlankOptionalFieldsBecomeNull() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setTitle("  Dal and rice  ");
        form.setDescription("   ");
        form.setPickupPostalCode("");

        FoodDonation saved = reload(service.create(donor.getId(), form).id());

        assertThat(saved.getTitle()).isEqualTo("Dal and rice");
        assertThat(saved.getDescription()).isNull();
        assertThat(saved.getPickupPostalCode()).isNull();
    }

    @Test
    void zeroAndNegativeQuantitiesAreRejected() {
        User donor = saveUser(Role.DONOR);
        for (String bad : List.of("0", "0.000", "-1", "-0.5")) {
            DonationForm form = validDonationForm();
            form.setQuantity(new BigDecimal(bad));

            assertThat(errorsOf(donor, form)).as("quantity " + bad).containsKey("quantity");
        }
    }

    @Test
    void quantityWithTooManyDecimalsOrDigitsIsRejected() {
        User donor = saveUser(Role.DONOR);
        for (String bad : List.of("1.2345", "1000000000")) {
            DonationForm form = validDonationForm();
            form.setQuantity(new BigDecimal(bad));

            assertThat(errorsOf(donor, form)).as("quantity " + bad).containsKey("quantity");
        }
    }

    @Test
    void smallestAndLargestAllowedQuantitiesAreAccepted() {
        User donor = saveUser(Role.DONOR);
        for (String ok : List.of("0.001", "999999999.999")) {
            DonationForm form = validDonationForm();
            form.setQuantity(new BigDecimal(ok));

            assertThat(reload(service.create(donor.getId(), form).id()).getQuantity()).isEqualByComparingTo(ok);
        }
    }

    @Test
    void deadlineInThePastIsRejected() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setPickupDeadline(form.getPickupDeadline().minusDays(1));

        assertThat(errorsOf(donor, form)).containsKey("pickupDeadline");
    }

    @Test
    void deadlineThatIsNotAfterPreparationTimeIsRejected() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        // prepared 3 minutes from now (inside the clock tolerance) and a deadline before that
        form.setPreparedAt(java.time.LocalDateTime.now(zone()).plusMinutes(3));
        form.setPickupDeadline(java.time.LocalDateTime.now(zone()).plusMinutes(2));

        assertThat(errorsOf(donor, form).get("pickupDeadline")).contains("after the preparation time");
    }

    @Test
    void preparationTimeInTheFutureIsRejected() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setPreparedAt(java.time.LocalDateTime.now(zone()).plusHours(1));

        assertThat(errorsOf(donor, form)).containsKey("preparedAt");
    }

    @Test
    void missingRequiredFieldsAreAllReported() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = new DonationForm();

        assertThat(errorsOf(donor, form)).containsKeys("title", "foodCategory", "quantity", "unit", "preparedAt",
                "storageRequirement", "pickupAddressLine", "pickupCity", "pickupDeadline");
    }

    @Test
    void blankTitleAndAddressAreRejected() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setTitle("   ");
        form.setPickupAddressLine(" ");

        assertThat(errorsOf(donor, form)).containsKeys("title", "pickupAddressLine");
    }

    @Test
    void tooLongTextIsRejectedBeforeReachingTheDatabase() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setTitle("t".repeat(151));
        form.setDescription("d".repeat(1001));
        form.setHandlingNotes("h".repeat(1001));
        form.setAllergenInfo("a".repeat(501));

        assertThat(errorsOf(donor, form)).containsKeys("title", "description", "handlingNotes", "allergenInfo");
    }

    // ---------- address lookup ----------

    @Test
    void theMapPositionIsWorkedOutFromTheAddress() {
        when(geocoder.locate(any(), any(), any())).thenReturn(Optional.of(new Coordinates(18.52043, 73.856744)));
        User donor = saveUser(Role.DONOR);

        FoodDonation saved = reload(service.create(donor.getId(), validDonationForm()).id());

        assertThat(saved.getPickupLatitude()).isEqualByComparingTo("18.520430");
        assertThat(saved.getPickupLongitude()).isEqualByComparingTo("73.856744");
    }

    @Test
    void anAddressThatCannotBeFoundStillSavesTheDonationWithoutAPosition() {
        User donor = saveUser(Role.DONOR);

        FoodDonation saved = reload(service.create(donor.getId(), validDonationForm()).id());

        assertThat(saved.getPickupAddressLine()).isNotBlank();
        assertThat(saved.getPickupLatitude()).isNull();
        assertThat(saved.getPickupLongitude()).isNull();
    }

    @Test
    void editingWithoutChangingTheAddressDoesNotLookItUpAgain() {
        when(geocoder.locate(any(), any(), any())).thenReturn(Optional.of(new Coordinates(18.5, 73.8)));
        User donor = saveUser(Role.DONOR);
        Long id = service.create(donor.getId(), validDonationForm()).id();

        DonationForm edit = service.getForEdit(donor.getId(), id);
        edit.setTitle("A new title");
        service.update(donor.getId(), id, edit);

        verify(geocoder, times(1)).locate(any(), any(), any());
        assertThat(reload(id).getPickupLatitude()).isEqualByComparingTo("18.5");
    }

    @Test
    void changingTheAddressMovesThePositionAndAnUnfoundOneClearsIt() {
        when(geocoder.locate(any(), any(), any())).thenReturn(Optional.of(new Coordinates(18.5, 73.8)));
        User donor = saveUser(Role.DONOR);
        Long id = service.create(donor.getId(), validDonationForm()).id();

        when(geocoder.locate(any(), any(), any())).thenReturn(Optional.of(new Coordinates(19.07, 72.87)));
        DonationForm moved = service.getForEdit(donor.getId(), id);
        moved.setPickupAddressLine("5 Marine Drive");
        service.update(donor.getId(), id, moved);
        assertThat(reload(id).getPickupLatitude()).isEqualByComparingTo("19.07");

        when(geocoder.locate(any(), any(), any())).thenReturn(Optional.empty());
        DonationForm lost = service.getForEdit(donor.getId(), id);
        lost.setPickupAddressLine("Somewhere unknown");
        service.update(donor.getId(), id, lost);
        assertThat(reload(id).getPickupLatitude()).isNull();
    }

    // ---------- the donor's own device location ----------

    @Test
    void aPositionFromTheDonorsDeviceIsUsedAndTheAddressIsNotLookedUp() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setDeviceLatitude(new BigDecimal("14.449372"));
        form.setDeviceLongitude(new BigDecimal("79.987376"));

        FoodDonation saved = reload(service.create(donor.getId(), form).id());

        assertThat(saved.getPickupLatitude()).isEqualByComparingTo("14.449372");
        assertThat(saved.getPickupLongitude()).isEqualByComparingTo("79.987376");
        org.mockito.Mockito.verifyNoInteractions(geocoder);
    }

    @Test
    void theDevicePositionWinsOverWhatTheAddressWouldGive() {
        when(geocoder.locate(any(), any(), any())).thenReturn(Optional.of(new Coordinates(18.5, 73.8)));
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setDeviceLatitude(new BigDecimal("14.45"));
        form.setDeviceLongitude(new BigDecimal("79.98"));

        FoodDonation saved = reload(service.create(donor.getId(), form).id());

        assertThat(saved.getPickupLatitude()).isEqualByComparingTo("14.45");
    }

    @Test
    void aDevicePositionCanBeAddedWhenEditing() {
        when(geocoder.locate(any(), any(), any())).thenReturn(Optional.of(new Coordinates(18.5, 73.8)));
        User donor = saveUser(Role.DONOR);
        Long id = service.create(donor.getId(), validDonationForm()).id();

        DonationForm edit = service.getForEdit(donor.getId(), id);
        edit.setDeviceLatitude(new BigDecimal("14.45"));
        edit.setDeviceLongitude(new BigDecimal("79.98"));
        service.update(donor.getId(), id, edit);

        assertThat(reload(id).getPickupLatitude()).isEqualByComparingTo("14.45");
        verify(geocoder, times(1)).locate(any(), any(), any()); // only the first save looked the address up
    }

    @Test
    void theStoredPositionIsNeverPutBackIntoTheEditForm() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setDeviceLatitude(new BigDecimal("14.45"));
        form.setDeviceLongitude(new BigDecimal("79.98"));
        Long id = service.create(donor.getId(), form).id();

        DonationForm edit = service.getForEdit(donor.getId(), id);

        assertThat(edit.getDeviceLatitude()).isNull();
        assertThat(edit.getDeviceLongitude()).isNull();
    }

    @Test
    void editingWithoutANewCaptureKeepsTheDevicePositionWhileTheAddressIsUnchanged() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setDeviceLatitude(new BigDecimal("14.45"));
        form.setDeviceLongitude(new BigDecimal("79.98"));
        Long id = service.create(donor.getId(), form).id();

        DonationForm edit = service.getForEdit(donor.getId(), id);
        edit.setTitle("Renamed");
        service.update(donor.getId(), id, edit);

        assertThat(reload(id).getPickupLatitude()).isEqualByComparingTo("14.45");
        org.mockito.Mockito.verifyNoInteractions(geocoder);
    }

    @Test
    void changingTheAddressWithoutANewCaptureLooksTheNewAddressUp() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setDeviceLatitude(new BigDecimal("14.45"));
        form.setDeviceLongitude(new BigDecimal("79.98"));
        Long id = service.create(donor.getId(), form).id();
        when(geocoder.locate(any(), any(), any())).thenReturn(Optional.of(new Coordinates(19.07, 72.87)));

        DonationForm moved = service.getForEdit(donor.getId(), id);
        moved.setPickupAddressLine("5 Marine Drive");
        moved.setPickupCity("Mumbai");
        service.update(donor.getId(), id, moved);

        assertThat(reload(id).getPickupLatitude()).isEqualByComparingTo("19.07");
    }

    @Test
    void aHalfPositionIsRefused() {
        User donor = saveUser(Role.DONOR);
        DonationForm onlyLatitude = validDonationForm();
        onlyLatitude.setDeviceLatitude(new BigDecimal("14.45"));
        DonationForm onlyLongitude = validDonationForm();
        onlyLongitude.setDeviceLongitude(new BigDecimal("79.98"));

        assertThat(errorsOf(donor, onlyLatitude)).containsKey("deviceLongitude");
        assertThat(errorsOf(donor, onlyLongitude)).containsKey("deviceLatitude");
    }

    @Test
    void impossiblePositionsAreRefused() {
        User donor = saveUser(Role.DONOR);
        DonationForm tooFarNorth = validDonationForm();
        tooFarNorth.setDeviceLatitude(new BigDecimal("90.000001"));
        tooFarNorth.setDeviceLongitude(new BigDecimal("10"));
        DonationForm tooFarEast = validDonationForm();
        tooFarEast.setDeviceLatitude(new BigDecimal("10"));
        tooFarEast.setDeviceLongitude(new BigDecimal("-180.5"));
        DonationForm tooPrecise = validDonationForm();
        tooPrecise.setDeviceLatitude(new BigDecimal("14.12345678"));
        tooPrecise.setDeviceLongitude(new BigDecimal("79.9"));
        DonationForm nullIsland = validDonationForm();
        nullIsland.setDeviceLatitude(BigDecimal.ZERO);
        nullIsland.setDeviceLongitude(BigDecimal.ZERO);

        assertThat(errorsOf(donor, tooFarNorth)).containsKey("deviceLatitude");
        assertThat(errorsOf(donor, tooFarEast)).containsKey("deviceLongitude");
        assertThat(errorsOf(donor, tooPrecise)).containsKey("deviceLatitude");
        assertThat(errorsOf(donor, nullIsland)).containsKey("deviceLatitude");
    }

    @Test
    void extremeButValidPositionsAreAccepted() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setDeviceLatitude(new BigDecimal("-90"));
        form.setDeviceLongitude(new BigDecimal("180"));

        FoodDonation saved = reload(service.create(donor.getId(), form).id());

        assertThat(saved.getPickupLatitude()).isEqualByComparingTo("-90");
        assertThat(saved.getPickupLongitude()).isEqualByComparingTo("180");
    }

    @Test
    void aRefusedPositionSavesNothing() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setDeviceLatitude(new BigDecimal("14.45"));
        long before = donationRepository.count();

        errorsOf(donor, form);

        assertThat(donationRepository.count()).isEqualTo(before);
    }

    @Test
    void aFailedLookupIsRetriedWhenTheDonationIsSavedAgain() {
        User donor = saveUser(Role.DONOR);
        Long id = service.create(donor.getId(), validDonationForm()).id();
        assertThat(reload(id).getPickupLatitude()).isNull();

        when(geocoder.locate(any(), any(), any())).thenReturn(Optional.of(new Coordinates(18.5, 73.8)));
        service.update(donor.getId(), id, service.getForEdit(donor.getId(), id));

        assertThat(reload(id).getPickupLatitude()).isEqualByComparingTo("18.5");
    }

    @Test
    void nothingIsSavedWhenValidationFails() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setQuantity(BigDecimal.ZERO);
        long before = donationRepository.count();

        errorsOf(donor, form);

        assertThat(donationRepository.count()).isEqualTo(before);
        assertThat(auditLogs.findAll()).noneMatch(a -> "DONATION_CREATED".equals(a.getAction())
                && a.getActor().getId().equals(donor.getId()));
    }

    @Test
    void onlyDonorsMayCreateDonations() {
        for (Role role : List.of(Role.RECIPIENT, Role.VOLUNTEER, Role.ADMIN)) {
            User user = role == Role.RECIPIENT ? saveRecipient(com.mealrelay.entity.VerificationStatus.VERIFIED)
                    : saveUser(role);

            assertThatThrownBy(() -> service.create(user.getId(), validDonationForm()))
                    .as("role " + role).isInstanceOf(AccessDeniedException.class);
        }
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void aSessionWithoutTheDonorRoleCannotCreate() {
        User donor = saveUser(Role.DONOR);

        assertThatThrownBy(() -> service.create(donor.getId(), validDonationForm()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void disabledDonorsCannotCreate() {
        User donor = saveUser(Role.DONOR);
        donor.setEnabled(false);
        users.saveAndFlush(donor);

        assertThatThrownBy(() -> service.create(donor.getId(), validDonationForm()))
                .isInstanceOf(AccessDeniedException.class);
    }

    // ---------- update ----------

    @Test
    void ownerCanEditDraftAndAvailableDonations() {
        User donor = saveUser(Role.DONOR);
        for (DonationStatus status : List.of(DonationStatus.DRAFT, DonationStatus.AVAILABLE)) {
            FoodDonation donation = saveDonation(donor, status);
            DonationForm form = validDonationForm();
            form.setTitle("Edited " + status);
            form.setQuantity(new BigDecimal("3.250"));

            DonationView view = service.update(donor.getId(), donation.getId(), form);

            FoodDonation saved = reload(donation.getId());
            assertThat(saved.getTitle()).isEqualTo("Edited " + status);
            assertThat(saved.getQuantity()).isEqualByComparingTo("3.25");
            assertThat(saved.getStatus()).as("editing never changes the status").isEqualTo(status);
            assertThat(view.title()).isEqualTo("Edited " + status);
        }
    }

    @Test
    void editingIsRefusedInEveryStateAfterReservationOrHandover() {
        User donor = saveUser(Role.DONOR);
        for (DonationStatus status : NOT_EDITABLE) {
            FoodDonation donation = saveDonation(donor, status);
            String originalTitle = donation.getTitle();
            DonationForm form = validDonationForm();
            form.setTitle("Sneaky change");

            assertThatThrownBy(() -> service.update(donor.getId(), donation.getId(), form))
                    .as("status " + status).isInstanceOf(InvalidDonationStateException.class);
            assertThatThrownBy(() -> service.getForEdit(donor.getId(), donation.getId()))
                    .as("getForEdit " + status).isInstanceOf(InvalidDonationStateException.class);
            assertThat(reload(donation.getId()).getTitle()).isEqualTo(originalTitle);
        }
    }

    @Test
    void updateIsValidatedLikeCreate() {
        User donor = saveUser(Role.DONOR);
        FoodDonation donation = saveDonation(donor, DonationStatus.DRAFT);
        DonationForm form = validDonationForm();
        form.setQuantity(new BigDecimal("-2"));
        form.setPickupDeadline(form.getPickupDeadline().minusDays(2));

        assertThatThrownBy(() -> service.update(donor.getId(), donation.getId(), form))
                .isInstanceOf(DonationValidationException.class)
                .satisfies(e -> assertThat(((DonationValidationException) e).getErrors())
                        .containsKeys("quantity", "pickupDeadline"));
        assertThat(reload(donation.getId()).getQuantity()).isEqualByComparingTo("5");
    }

    @Test
    void anotherDonorCannotEditPublishCancelOrReadSomeoneElsesDonation() {
        User owner = saveUser(Role.DONOR);
        User intruder = saveUser(Role.DONOR);
        FoodDonation donation = saveDonation(owner, DonationStatus.DRAFT);
        Long id = donation.getId();

        assertThatThrownBy(() -> service.update(intruder.getId(), id, validDonationForm()))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.publish(intruder.getId(), id)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.cancel(intruder.getId(), id)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.get(intruder.getId(), id)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.getForEdit(intruder.getId(), id)).isInstanceOf(AccessDeniedException.class);

        FoodDonation unchanged = reload(id);
        assertThat(unchanged.getStatus()).isEqualTo(DonationStatus.DRAFT);
        assertThat(unchanged.getTitle()).isEqualTo(donation.getTitle());
    }

    @Test
    void recipientsAndVolunteersCannotTouchDonations() {
        User owner = saveUser(Role.DONOR);
        FoodDonation donation = saveDonation(owner, DonationStatus.AVAILABLE);
        User recipient = saveRecipient(com.mealrelay.entity.VerificationStatus.VERIFIED);
        User volunteer = saveUser(Role.VOLUNTEER);

        for (User outsider : List.of(recipient, volunteer)) {
            assertThatThrownBy(() -> service.get(outsider.getId(), donation.getId()))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> service.cancel(outsider.getId(), donation.getId()))
                    .isInstanceOf(AccessDeniedException.class);
        }
        assertThat(reload(donation.getId()).getStatus()).isEqualTo(DonationStatus.AVAILABLE);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void anAdministratorCanModifyAnyDonationAndTheirIdIsAudited() {
        User owner = saveUser(Role.DONOR);
        User admin = saveUser(Role.ADMIN);
        FoodDonation donation = saveDonation(owner, DonationStatus.DRAFT);
        DonationForm form = validDonationForm();
        form.setTitle("Fixed by admin");

        service.update(admin.getId(), donation.getId(), form);
        service.publish(admin.getId(), donation.getId());
        service.cancel(admin.getId(), donation.getId());

        FoodDonation saved = reload(donation.getId());
        assertThat(saved.getTitle()).isEqualTo("Fixed by admin");
        assertThat(saved.getStatus()).isEqualTo(DonationStatus.CANCELLED);
        assertThat(saved.getDonor().getId()).as("ownership is unchanged").isEqualTo(owner.getId());
        assertThat(auditLogs.findByEntityTypeAndEntityIdOrderByOccurredAtAsc("FoodDonation", donation.getId()))
                .extracting(a -> a.getActor().getId()).containsOnly(admin.getId());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void aDisabledAdministratorIsRefused() {
        User owner = saveUser(Role.DONOR);
        User admin = saveUser(Role.ADMIN);
        admin.setEnabled(false);
        users.saveAndFlush(admin);
        FoodDonation donation = saveDonation(owner, DonationStatus.DRAFT);

        assertThatThrownBy(() -> service.cancel(admin.getId(), donation.getId()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void unknownDonationIsNotFound() {
        User donor = saveUser(Role.DONOR);

        assertThatThrownBy(() -> service.get(donor.getId(), 999_999_999L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---------- publish ----------

    @Test
    void publishMovesDraftToAvailableAndIsAudited() {
        User donor = saveUser(Role.DONOR);
        DonationView draft = service.create(donor.getId(), validDonationForm());

        DonationView published = service.publish(donor.getId(), draft.id());

        assertThat(published.status()).isEqualTo(DonationStatus.AVAILABLE);
        assertThat(reload(draft.id()).getStatus()).isEqualTo(DonationStatus.AVAILABLE);
        assertThat(auditLogs.findByEntityTypeAndEntityIdOrderByOccurredAtAsc("FoodDonation", draft.id()))
                .extracting(AuditLog::getAction).containsExactly("DONATION_CREATED", "DONATION_PUBLISHED");
    }

    @Test
    void publishRequiresHandlingNotesAndAllergenInformation() {
        User donor = saveUser(Role.DONOR);
        DonationForm form = validDonationForm();
        form.setHandlingNotes(null);
        form.setAllergenInfo("  ");
        DonationView draft = service.create(donor.getId(), form);

        assertThatThrownBy(() -> service.publish(donor.getId(), draft.id()))
                .isInstanceOf(DonationValidationException.class)
                .satisfies(e -> assertThat(((DonationValidationException) e).getErrors())
                        .containsKeys("handlingNotes", "allergenInfo"));
        assertThat(reload(draft.id()).getStatus()).isEqualTo(DonationStatus.DRAFT);
    }

    @Test
    void publishIsRefusedWhenTheDeadlineHasPassedInTheMeantime() {
        User donor = saveUser(Role.DONOR);
        FoodDonation draft = saveDonation(donor, DonationStatus.DRAFT);
        Instant now = Instant.now();
        draft.setPreparedAt(now.minus(6, ChronoUnit.HOURS));
        draft.setPickupDeadline(now.minus(1, ChronoUnit.HOURS));
        donationRepository.saveAndFlush(draft);

        assertThatThrownBy(() -> service.publish(donor.getId(), draft.getId()))
                .isInstanceOf(DonationValidationException.class)
                .satisfies(e -> assertThat(((DonationValidationException) e).getErrors())
                        .containsKey("pickupDeadline"));
        assertThat(reload(draft.getId()).getStatus()).isEqualTo(DonationStatus.DRAFT);
    }

    @Test
    void publishingTwiceOrFromAnyOtherStateIsRefused() {
        User donor = saveUser(Role.DONOR);
        for (DonationStatus status : DonationStatus.values()) {
            if (status == DonationStatus.DRAFT) {
                continue;
            }
            FoodDonation donation = saveDonation(donor, status);

            assertThatThrownBy(() -> service.publish(donor.getId(), donation.getId()))
                    .as("publish from " + status).isInstanceOf(InvalidDonationStateException.class);
            assertThat(reload(donation.getId()).getStatus()).isEqualTo(status);
        }
    }

    // ---------- cancel ----------

    @Test
    void draftAndAvailableDonationsCanBeCancelled() {
        User donor = saveUser(Role.DONOR);
        for (DonationStatus status : List.of(DonationStatus.DRAFT, DonationStatus.AVAILABLE)) {
            FoodDonation donation = saveDonation(donor, status);

            DonationView view = service.cancel(donor.getId(), donation.getId());

            assertThat(view.status()).isEqualTo(DonationStatus.CANCELLED);
            assertThat(reload(donation.getId()).getStatus()).isEqualTo(DonationStatus.CANCELLED);
            assertThat(auditLogs.findByEntityTypeAndEntityIdOrderByOccurredAtAsc("FoodDonation", donation.getId()))
                    .extracting(AuditLog::getAction).containsExactly("DONATION_CANCELLED");
        }
    }

    @Test
    void reservedHandedOverAndFinishedDonationsCannotBeCancelled() {
        User donor = saveUser(Role.DONOR);
        for (DonationStatus status : NOT_EDITABLE) {
            FoodDonation donation = saveDonation(donor, status);

            assertThatThrownBy(() -> service.cancel(donor.getId(), donation.getId()))
                    .as("cancel from " + status).isInstanceOf(InvalidDonationStateException.class);
            assertThat(reload(donation.getId()).getStatus()).isEqualTo(status);
        }
    }

    // ---------- view flags ----------

    @Test
    void viewFlagsFollowTheStatus() {
        User donor = saveUser(Role.DONOR);
        for (DonationStatus status : DonationStatus.values()) {
            DonationView view = service.get(donor.getId(), saveDonation(donor, status).getId());

            assertThat(view.editable()).as(status + " editable").isEqualTo(DonationTransitions.isEditable(status));
            assertThat(view.publishable()).as(status + " publishable").isEqualTo(status == DonationStatus.DRAFT);
            assertThat(view.cancellable()).as(status + " cancellable")
                    .isEqualTo(DonationTransitions.isAllowed(status, DonationStatus.CANCELLED));
            assertThat(view.deadlinePassed()).as(status + " deadline not passed").isFalse();
        }
    }

    @Test
    void deadlinePassedIsFlaggedOnlyForOpenDonations() {
        User donor = saveUser(Role.DONOR);
        Instant now = Instant.now();
        for (DonationStatus status : DonationStatus.values()) {
            FoodDonation donation = saveDonation(donor, status);
            donation.setPreparedAt(now.minus(8, ChronoUnit.HOURS));
            donation.setPickupDeadline(now.minus(1, ChronoUnit.HOURS));
            donationRepository.saveAndFlush(donation);
            boolean open = status == DonationStatus.DRAFT || status == DonationStatus.AVAILABLE
                    || status == DonationStatus.RESERVED;

            assertThat(service.get(donor.getId(), donation.getId()).deadlinePassed())
                    .as(status.name()).isEqualTo(open);
        }
    }

    // ---------- list, filter, sort, page ----------

    private DonationSearchCriteria criteria(DonationStatus status, FoodCategory category, String text,
                                            DonationSort sort, boolean descending, int page, int size) {
        return new DonationSearchCriteria(status, category, text, sort, descending, page, size);
    }

    @Test
    void listShowsOnlyTheDonorsOwnDonations() {
        User me = saveUser(Role.DONOR);
        User other = saveUser(Role.DONOR);
        FoodDonation mine = saveDonation(me, DonationStatus.AVAILABLE);
        saveDonation(other, DonationStatus.AVAILABLE);

        Page<DonationView> page = service.listOwn(me.getId(), DonationSearchCriteria.defaults());

        assertThat(page.getContent()).extracting(DonationView::id).containsExactly(mine.getId());
    }

    @Test
    void listFiltersByStatus() {
        User donor = saveUser(Role.DONOR);
        saveDonation(donor, DonationStatus.DRAFT);
        FoodDonation available = saveDonation(donor, DonationStatus.AVAILABLE);
        saveDonation(donor, DonationStatus.CANCELLED);

        Page<DonationView> page = service.listOwn(donor.getId(),
                criteria(DonationStatus.AVAILABLE, null, null, DonationSort.CREATED, true, 0, 10));

        assertThat(page.getContent()).extracting(DonationView::id).containsExactly(available.getId());
    }

    @Test
    void listFiltersByCategory() {
        User donor = saveUser(Role.DONOR);
        saveDonation(donor, DonationStatus.AVAILABLE);
        FoodDonation bakery = saveDonation(donor, DonationStatus.AVAILABLE);
        bakery.setFoodCategory(FoodCategory.BAKERY);
        donationRepository.saveAndFlush(bakery);

        Page<DonationView> page = service.listOwn(donor.getId(),
                criteria(null, FoodCategory.BAKERY, null, DonationSort.CREATED, true, 0, 10));

        assertThat(page.getContent()).extracting(DonationView::id).containsExactly(bakery.getId());
    }

    @Test
    void listFiltersByTitleIgnoringCaseAndTreatsWildcardsAsPlainText() {
        User donor = saveUser(Role.DONOR);
        FoodDonation curry = saveDonation(donor, DonationStatus.AVAILABLE);
        curry.setTitle("Vegetable CURRY");
        FoodDonation percent = saveDonation(donor, DonationStatus.AVAILABLE);
        percent.setTitle("100% fresh");
        FoodDonation other = saveDonation(donor, DonationStatus.AVAILABLE);
        other.setTitle("Plain rice");
        donationRepository.saveAllAndFlush(List.of(curry, percent, other));

        assertThat(service.listOwn(donor.getId(), criteria(null, null, "curry", DonationSort.CREATED, true, 0, 10))
                .getContent()).extracting(DonationView::id).containsExactly(curry.getId());
        assertThat(service.listOwn(donor.getId(), criteria(null, null, "%", DonationSort.CREATED, true, 0, 10))
                .getContent()).extracting(DonationView::id).containsExactly(percent.getId());
        assertThat(service.listOwn(donor.getId(), criteria(null, null, "_", DonationSort.CREATED, true, 0, 10))
                .getContent()).isEmpty();
    }

    @Test
    void listSortsByTitleAndByDeadlineInBothDirections() {
        User donor = saveUser(Role.DONOR);
        Instant now = Instant.now();
        FoodDonation b = saveDonation(donor, DonationStatus.AVAILABLE);
        b.setTitle("B item");
        b.setPickupDeadline(now.plus(2, ChronoUnit.HOURS));
        FoodDonation a = saveDonation(donor, DonationStatus.AVAILABLE);
        a.setTitle("A item");
        a.setPickupDeadline(now.plus(5, ChronoUnit.HOURS));
        FoodDonation c = saveDonation(donor, DonationStatus.AVAILABLE);
        c.setTitle("C item");
        c.setPickupDeadline(now.plus(3, ChronoUnit.HOURS));
        donationRepository.saveAllAndFlush(List.of(a, b, c));

        assertThat(service.listOwn(donor.getId(), criteria(null, null, null, DonationSort.TITLE, false, 0, 10))
                .getContent()).extracting(DonationView::title).containsExactly("A item", "B item", "C item");
        assertThat(service.listOwn(donor.getId(), criteria(null, null, null, DonationSort.TITLE, true, 0, 10))
                .getContent()).extracting(DonationView::title).containsExactly("C item", "B item", "A item");
        assertThat(service.listOwn(donor.getId(), criteria(null, null, null, DonationSort.DEADLINE, false, 0, 10))
                .getContent()).extracting(DonationView::title).containsExactly("B item", "C item", "A item");
    }

    @Test
    void listPagesWithoutGapsOrDuplicates() {
        User donor = saveUser(Role.DONOR);
        for (int i = 0; i < 25; i++) {
            saveDonation(donor, DonationStatus.AVAILABLE);
        }
        List<Long> seen = new ArrayList<>();

        Page<DonationView> first = service.listOwn(donor.getId(),
                criteria(null, null, null, DonationSort.STATUS, true, 0, 10));
        assertThat(first.getTotalElements()).isEqualTo(25);
        assertThat(first.getTotalPages()).isEqualTo(3);
        for (int p = 0; p < 3; p++) {
            Page<DonationView> page = service.listOwn(donor.getId(),
                    criteria(null, null, null, DonationSort.STATUS, true, p, 10));
            page.getContent().forEach(v -> seen.add(v.id()));
            assertThat(page.getContent()).hasSize(p < 2 ? 10 : 5);
        }

        assertThat(seen).hasSize(25).doesNotHaveDuplicates();
        assertThat(service.listOwn(donor.getId(), criteria(null, null, null, DonationSort.STATUS, true, 9, 10))
                .getContent()).isEmpty();
    }

    @Test
    void listSizeIsCappedByTheCriteria() {
        User donor = saveUser(Role.DONOR);
        for (int i = 0; i < 3; i++) {
            saveDonation(donor, DonationStatus.AVAILABLE);
        }

        Page<DonationView> page = service.listOwn(donor.getId(),
                criteria(null, null, null, DonationSort.CREATED, true, 0, 100_000));

        assertThat(page.getSize()).isEqualTo(DonationSearchCriteria.MAX_SIZE);
    }

    @Test
    void onlyDonorsHaveDonationLists() {
        User volunteer = saveUser(Role.VOLUNTEER);

        assertThatThrownBy(() -> service.listOwn(volunteer.getId(), DonationSearchCriteria.defaults()))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.statusCounts(volunteer.getId())).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void statusCountsIncludeZeroForMissingStatuses() {
        User donor = saveUser(Role.DONOR);
        saveDonation(donor, DonationStatus.AVAILABLE);
        saveDonation(donor, DonationStatus.AVAILABLE);
        saveDonation(donor, DonationStatus.COMPLETED);
        saveDonation(saveUser(Role.DONOR), DonationStatus.AVAILABLE);

        Map<DonationStatus, Long> counts = service.statusCounts(donor.getId());

        assertThat(counts).containsOnlyKeys(DonationStatus.values());
        assertThat(counts.get(DonationStatus.AVAILABLE)).isEqualTo(2);
        assertThat(counts.get(DonationStatus.COMPLETED)).isEqualTo(1);
        assertThat(counts.get(DonationStatus.EXPIRED)).isZero();
    }
}
