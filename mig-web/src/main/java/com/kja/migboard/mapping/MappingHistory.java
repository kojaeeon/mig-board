package com.kja.migboard.mapping;
public record MappingHistory(long historyId,long mappingId,int version,String track,String sourceTable,
    String sourceColumn,String targetTable,String targetColumn,String businessName,String transformRule,
    String owner,String status,String changedAt,String reviewNote,String actor,String action) {}
