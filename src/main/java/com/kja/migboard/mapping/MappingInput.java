package com.kja.migboard.mapping;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record MappingInput(
    @NotBlank @Pattern(regexp="ORACLE_TIBERO|TIBERO_UPGRADE|INHOUSE") String track,
    @NotBlank @Size(max=128) String sourceTable,
    @NotBlank @Size(max=128) String sourceColumn,
    @NotBlank @Size(max=128) String targetTable,
    @NotBlank @Size(max=128) String targetColumn,
    @NotBlank @Size(max=160) String businessName,
    @NotBlank @Size(max=2000) String transformRule
) {}
