package com.seatreserve.web;

import com.seatreserve.user.User;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class WebForms {

    public record RegisterForm(
            @NotBlank(message = "Email is required")
            @Email(message = "Invalid email format")
            String email,

            @NotBlank(message = "Password is required")
            @Size(min = 6, message = "Password must be at least 6 characters")
            String password,

            @NotNull(message = "Role is required")
            User.Role role
    ) {}

    public record CreateEventForm(
            @NotBlank(message = "Event name is required")
            String name,

            @NotBlank(message = "Venue location is required")
            String venue,

            @NotNull(message = "Start time is required")
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            LocalDateTime startTime
    ) {}

    public record CreateSessionForm(
            @NotBlank(message = "Session title is required")
            String title,

            String description,

            @NotNull(message = "Start time is required")
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            LocalDateTime startTime,

            @NotNull(message = "End time is required")
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            LocalDateTime endTime,

            @NotNull(message = "Capacity is required")
            @Min(value = 1, message = "Capacity must be at least 1")
            Integer capacity,

            @NotNull(message = "Price is required")
            @DecimalMin(value = "0.00", message = "Price cannot be negative")
            BigDecimal price
    ) {}

    public record ProfileForm(
            @Size(max = 120, message = "Name can be at most 120 characters")
            String fullName,

            @Size(max = 30, message = "Phone can be at most 30 characters")
            @jakarta.validation.constraints.Pattern(regexp = "^[0-9+()\\-\\s.]*$", message = "Use digits, spaces and + ( ) - . only")
            String phone,

            @Size(max = 160, message = "Organization can be at most 160 characters")
            String organization,

            @Size(max = 500, message = "About can be at most 500 characters")
            String about
    ) {}

    public record PasswordForm(
            @NotBlank(message = "Enter your current password")
            String currentPassword,

            @NotBlank(message = "Enter a new password")
            @Size(min = 6, max = 100, message = "Password must be 6 to 100 characters")
            String newPassword,

            @NotBlank(message = "Repeat the new password")
            String confirmPassword
    ) {}
}
