package com.kja.migboard.contract;

public record EvidenceRow(String attempt,String documentId,int version,String mdSha256,String status,boolean lab,long sourceRows,long targetRows,
    long identicalRows,String expectedSha256,String startedAt,String finishedAt,String importedBy,String importedAt) {}
