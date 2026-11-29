package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.dto.RecipientProfileForm;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.ProfileValidationException;
import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;

@WithMockUser(roles = "RECIPIENT")
class RecipientProfileServiceTests extends IntegrationTestBase {

    @Autowired
    private RecipientProfileService service;

    private static RecipientProfileForm validForm() {
        RecipientProfileForm form = new RecipientProfileForm();
        form.setLatitude(new BigDecimal("18.5204"));
        form.setLongitude(new BigDecimal("73.8567"));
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
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        service.update(recipient.getId(), validForm());
        organizations.flush();

        Organization saved = organizations.findById(recipient.getOrganization().getId()).orElseThrow();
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
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        service.update(recipient.getId(), validForm());

        RecipientProfileForm loaded = service.get(recipient.getId());

        assertThat(loaded.getMaxTravelKm()).isEqualTo(15);
        assertThat(loaded.isHasRefrigeration()).isTrue();
        assertThat(loaded.getPreferredCategories()).containsExactlyInAnyOrder(FoodCategory.BAKERY, FoodCategory.DAIRY);
        assertThat(service.hasLocation(recipient.getId())).isTrue();
    }

    @Test
    void anEmptyFormClearsEverythingAndTheLocation() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        service.update(recipient.getId(), validForm());

        service.update(recipient.getId(), new RecipientProfileForm());
        organizations.flush();

        Organization saved = organizations.findById(recipient.getOrganization().getId()).orElseThrow();
        assertThat(saved.getLatitude()).isNull();
        assertThat(saved.getMaxTravelKm()).isNull();
        assertThat(saved.isHasRefrigeration()).isFalse();
        assertThat(saved.getPreferredCategories()).isEmpty();
        assertThat(saved.getContactPhone()).isNull();
        assertThat(service.hasLocation(recipient.getId())).isFalse();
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
    void latitudeAndLongitudeMustComeTogether() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        RecipientProfileForm onlyLatitude = validForm();
        onlyLatitude.setLongitude(null);
        RecipientProfileForm onlyLongitude = validForm();
        onlyLongitude.setLatitude(null);

        assertThat(errorsOf(recipient, onlyLatitude)).containsKey("longitude");
        assertThat(errorsOf(recipient, onlyLongitude)).containsKey("latitude");
    }

    @Test
    void coordinatesMustBeOnEarth() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        RecipientProfileForm form = validForm();
        form.setLatitude(new BigDecimal("90.000001"));
        form.setLongitude(new BigDecimal("-180.5"));

        assertThat(errorsOf(recipient, form)).containsKeys("latitude", "longitude");
    }

    @Test
    void extremeButValidCoordinatesAreAccepted() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        RecipientProfileForm form = validForm();
        form.setLatitude(new BigDecimal("-90"));
        form.setLongitude(new BigDecimal("180"));

        service.update(recipient.getId(), form);

        assertThat(service.hasLocation(recipient.getId())).isTrue();
    }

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
