package com.mealrelay.dto;

import com.mealrelay.entity.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Public registration input. It deliberately has no field for enabled, verification status or ids,
 * so a crafted request cannot set them (mass-assignment protection). It has no toString so a
 * password can never end up in a log line by accident.
 */
public class RegistrationForm {

    @NotBlank(message = "Please enter your name")
    @Size(max = 100, message = "Name must be at most 100 characters")
    private String displayName;

    @NotBlank(message = "Please enter your email")
    @Email(message = "Please enter a valid email address")
    @Size(max = 254, message = "Email must be at most 254 characters")
    private String email;

    @NotBlank(message = "Please choose a password")
    private String password;

    @NotBlank(message = "Please repeat your password")
    private String confirmPassword;

    @NotNull(message = "Please choose an account type")
    private Role role;

    @Size(max = 150, message = "Organization name must be at most 150 characters")
    private String organizationName;

    @Size(max = 200, message = "Address must be at most 200 characters")
    private String addressLine;

    @Size(max = 100, message = "City must be at most 100 characters")
    private String city;

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getConfirmPassword() {
        return confirmPassword;
    }

    public void setConfirmPassword(String confirmPassword) {
        this.confirmPassword = confirmPassword;
    }

    public Role getRole() {
        return role;
    }

    public void setRole(Role role) {
        this.role = role;
    }

    public String getOrganizationName() {
        return organizationName;
    }

    public void setOrganizationName(String organizationName) {
        this.organizationName = organizationName;
    }

    public String getAddressLine() {
        return addressLine;
    }

    public void setAddressLine(String addressLine) {
        this.addressLine = addressLine;
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }
}
