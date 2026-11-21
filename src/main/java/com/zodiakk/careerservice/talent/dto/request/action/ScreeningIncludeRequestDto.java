package com.zodiakk.careerservice.talent.dto.request.action;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;
import java.util.UUID;

@Schema(description = "Employees from a screening result to nominate into the reserve")
public record ScreeningIncludeRequestDto(
        @NotEmpty
        @Schema(description = "Employee ids selected from the screening")
        List<UUID> employeeIds
) {
}
