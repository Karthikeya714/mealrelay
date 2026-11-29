package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.dto.RecipientProfileForm;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.ProfileValidationException;
import com.mealrelay.service.geo.Geocoder;
import com.mealrelay.service.matching.Coordinates;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@WithMockUser(roles = "RECIPIENT")
class RecipientProfileServiceTests extends IntegrationTestBase {

    @Autowired
    private RecipientProfileService service;

    @MockitoBean
    private Geocoder geocoder;

    private void addressFoundAt(double latitude, double longitude) {
        when(geocoder.locate(any(), any(), any())).thenReturn(Optional.of(new Coordinates(latitude, longitude)));
    }

    private static RecipientProfileForm validForm() {
        RecipientProfileForm form = new RecipientProfileForm();
        form.setAddressLine("12 River Road");
        form.setCity("Pune");
        form.setPostalCode("411001");
        form.setMaxTravelKm(15);
        form.setHasRefrigeration(true);
        form.setHasFreezer(false);
        form.setPreferredCategories(EnumSet.of(FoodCategory.BAKERY, FoodCategory.DAIRY));
        form.setContactPhone("+91 20 5555 0100");
        return form;
    }

    private Map<String, String> errorsOf(User recipient, RecipientProfileForm form) {
        return org.junit.jupiter.api.Assertions.assertThrows(ProfileValidationException.class,
                () -> service.update(recipient.getId(), form)).getErrors();
    }

    @Test
    void updateStoresTheProfileOnTheRecipientsOwnOrganization() {
        addressFoundAt(18.5204, 73.8567);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        boolean located = service.update(recipient.getId(), validForm());
        organizations.flush();

        assertThat(located).isTrue();
        Organization saved = organizations.findById(recipient.getOrganization().getId()).orElseThrow();
        assertThat(saved.getAddressLine()).isEqualTo("12 River Road");
        assertThat(saved.getCity()).isEqualTo("Pune");
        assertThat(saved.getPostalCode()).isEqualTo("411001");
        assertThat(saved.getLatitude()).isEqualByComparingTo("18.5204");
        assertThat(saved.getLongitude()).isEqualByComparingTo("73.8567");
        assertThat(saved.getMaxTravelKm()).isEqualTo(15);
        assertThat(saved.isHasRefrigeration()).isTrue();
        assertThat(saved.isHasFreezer()).isFalse();
        assertThat(saved.getPreferredCategories()).containsExactlyInAnyOrder(FoodCategory.BAKERY, FoodCategory.DAIRY);
        assertThat(saved.getContactPhone()).isEqualTo("+91 20 5555 0100");
    }

    @Test
    void getReturnsWhatWasSaved() {
        addressFoundAt(18.5204, 73.8567);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        service.update(recipient.getId(), validForm());

        RecipientProfileForm loaded = service.get(recipient.getId());

        assertThat(loaded.getAddressLine()).isEqualTo("12 River Road");
        assertThat(loaded.getCity()).isEqualTo("Pune");
        assertThat(loaded.getMaxTravelKm()).isEqualTo(15);
        assertThat(loaded.isHasRefrigeration()).isTrue();
        assertThat(loaded.getPreferredCategories()).containsExactlyInAnyOrder(FoodCategory.BAKERY, FoodCategory.DAIRY);
        assertThat(service.hasLocation(recipient.getId())).isTrue();
    }

    @Test
    void leavingTheOptionsEmptyClearsThemButKeepsTheAddressAndLocation() {
        addressFoundAt(18.5204, 73.8567);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        service.update(recipient.getId(), validForm());

        RecipientProfileForm onlyAddress = new RecipientProfileForm();
        onlyAddress.setAddressLine("12 River Road");
        onlyAddress.setCity("Pune");
        onlyAddress.setPostalCode("411001");
        service.update(recipient.getId(), onlyAddress);
        organizations.flush();

        Organization saved = organizations.findById(recipient.getOrganization().getId()).orElseThrow();
        assertThat(saved.getMaxTravelKm()).isNull();
        assertThat(saved.isHasRefrigeration()).isFalse();
        assertThat(saved.getPreferredCategories()).isEmpty();
        assertThat(saved.getContactPhone()).isNull();
        assertThat(service.hasLocation(recipient.getId())).isTrue();
    }

    // ---------- address lookup ----------

    @Test
    void anAddressThatCannotBeFoundStillSavesButHasNoDistance() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        boolean located = service.update(recipient.getId(), validForm());
        organizations.flush();

        assertThat(located).isFalse();
        Organization saved = organizations.findById(recipient.getOrganization().getId()).orElseThrow();
        assertThat(saved.getAddressLine()).isEqualTo("12 River Road");
        assertThat(saved.getMaxTravelKm()).isEqualTo(15);
        assertThat(service.hasLocation(recipient.getId())).isFalse();
    }

    @Test
    void anUnchangedAddressIsNotLookedUpAgain() {
        addressFoundAt(18.5204, 73.8567);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        service.update(recipient.getId(), validForm());
        RecipientProfileForm again = validForm();
        again.setMaxTravelKm(30);
        service.update(recipient.getId(), again);

        verify(geocoder, times(1)).locate(any(), any(), any());
        assertThat(service.hasLocation(recipient.getId())).isTrue();
    }

    @Test
    void aChangedAddressIsLookedUpAgainAndMovesThePoint() {
        addressFoundAt(18.5204, 73.8567);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        service.update(recipient.getId(), validForm());

        addressFoundAt(19.0760, 72.8777);
        RecipientProfileForm moved = validForm();
        moved.setAddressLine("5 Marine Drive");
        moved.setCity("Mumbai");
        service.update(recipient.getId(), moved);
        organizations.flush();

        Organization saved = organizations.findById(recipient.getOrganization().getId()).orElseThrow();
        assertThat(saved.getLatitude()).isEqualByComparingTo("19.076");
        assertThat(saved.getLongitude()).isEqualByComparingTo("72.8777");
        verify(geocoder).locate("5 Marine Drive", "Mumbai", "411001");
    }

    @Test
    void movingToAnAddressThatCannotBeFoundDropsTheOldPoint() {
        addressFoundAt(18.5204, 73.8567);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        service.update(recipient.getId(), validForm());

        when(geocoder.locate(any(), any(), any())).thenReturn(Optional.empty());
        RecipientProfileForm moved = validForm();
        moved.setAddressLine("Nowhere in particular");
        boolean located = service.update(recipient.getId(), moved);

        assertThat(located).isFalse();
        assertThat(service.hasLocation(recipient.getId())).isFalse();
    }

    @Test
    void aFailedLookupIsRetriedOnTheNextSaveEvenIfTheAddressIsTheSame() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        service.update(recipient.getId(), validForm());
        assertThat(service.hasLocation(recipient.getId())).isFalse();

        addressFoundAt(18.5204, 73.8567);
        boolean located = service.update(recipient.getId(), validForm());

        assertThat(located).isTrue();
        assertThat(service.hasLocation(recipient.getId())).isTrue();
    }

    @Test
    void addressAndCityAreRequiredAndLimited() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        RecipientProfileForm blank = validForm();
        blank.setAddressLine("  ");
        blank.setCity("");
        RecipientProfileForm tooLong = validForm();
        tooLong.setAddressLine("x".repeat(201));
        tooLong.setPostalCode("9".repeat(21));

        assertThat(errorsOf(recipient, blank)).containsKeys("addressLine", "city");
        assertThat(errorsOf(recipient, tooLong)).containsKeys("addressLine", "postalCode");
        verifyNoInteractions(geocoder);
    }

    @Test
    void organizationsStillAwaitingVerificationMayPrepareTheirProfile() {
        User recipient = saveRecipient(VerificationStatus.PENDING);

        service.update(recipient.getId(), validForm());

        assertThat(service.get(recipient.getId()).getMaxTravelKm()).isEqualTo(15);
    }

    @Test
    void updatingNeverChangesVerificationStatusOrName() {
        User recipient = saveRecipient(VerificationStatus.PENDING);
        String name = recipient.getOrganization().getName();

        service.update(recipient.getId(), validForm());
        organizations.flush();

        Organization saved = organizations.findById(recipient.getOrganization().getId()).orElseThrow();
        assertThat(saved.getVerificationStatus()).isEqualTo(VerificationStatus.PENDING);
        assertThat(saved.getName()).isEqualTo(name);
    }

    @Test
    void onlyTheActingUsersOwnOrganizationIsChanged() {
        User mine = saveRecipient(VerificationStatus.VERIFIED);
        User other = saveRecipient(VerificationStatus.VERIFIED);

        service.update(mine.getId(), validForm());
        organizations.flush();

        assertThat(organizations.findById(other.getOrganization().getId()).orElseThrow().getMaxTravelKm()).isNull();
    }

    // ---------- validation ----------

    @Test
    void travelLimitMustBeBetween1And500() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        for (int invalid : new int[] {0, -3, 501}) {
            RecipientProfileForm form = validForm();
            form.setMaxTravelKm(invalid);
            assertThat(errorsOf(recipient, form)).as("limit " + invalid).containsKey("maxTravelKm");
        }
        for (int valid : new int[] {1, 500}) {
            RecipientProfileForm form = validForm();
            form.setMaxTravelKm(valid);
            service.update(recipient.getId(), form);
        }
    }

    @Test
    void phoneNumberRejectsLettersAndExcessLength() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        RecipientProfileForm letters = validForm();
        letters.setContactPhone("call me <b>");
        RecipientProfileForm tooLong = validForm();
        tooLong.setContactPhone("1".repeat(31));

        assertThat(errorsOf(recipient, letters)).containsKey("contactPhone");
        assertThat(errorsOf(recipient, tooLong)).containsKey("contactPhone");
    }

    @Test
    void anInvalidUpdateChangesNothing() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        service.update(recipient.getId(), validForm());
        RecipientProfileForm broken = validForm();
        broken.setMaxTravelKm(9999);
        broken.setHasFreezer(true);

        errorsOf(recipient, broken);

        assertThat(service.get(recipient.getId()).getMaxTravelKm()).isEqualTo(15);
        assertThat(service.get(recipient.getId()).isHasFreezer()).isFalse();
    }

    // ---------- access and audit ----------

    @Test
    void updateIsAudited() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        service.update(recipient.getId(), validForm());
        auditLogs.flush();

        assertThat(auditLogs.findAll()).filteredOn(log -> log.getAction().equals("RECIPIENT_PROFILE_UPDATED"))
                .extracting(AuditLog::getEntityId).contains(recipient.getOrganization().getId());
    }

    @Test
    @WithMockUser(roles = "DONOR")
    void otherRolesCannotUseTheService() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        assertThatThrownBy(() -> service.get(recipient.getId())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.update(recipient.getId(), validForm())).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aDonorAccountCannotEditAProfileEvenWithTheRecipientRole() {
        User donor = saveUser(Role.DONOR);

        assertThatThrownBy(() -> service.update(donor.getId(), validForm())).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aDisabledRecipientCannotEditTheProfile() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        recipient.setEnabled(false);
        users.saveAndFlush(recipient);

        assertThatThrownBy(() -> service.update(recipient.getId(), validForm())).isInstanceOf(AccessDeniedException.class);
    }
}
