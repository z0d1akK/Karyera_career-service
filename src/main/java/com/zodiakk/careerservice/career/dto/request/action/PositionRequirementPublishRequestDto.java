package com.zodiakk.careerservice.career.dto.request.action;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PositionRequirementPublishRequestDto {

    @Schema(description = "Row version from the last read")
    @NotNull
    private Long expectedVersion;
}
