package com.kja.migboard.mapping;

public record Mapping(long id, String track, String sourceTable, String sourceColumn,
    String targetTable, String targetColumn, String businessName, String transformRule,
    String owner, String status, int version, String changedAt, String reviewNote) {}
