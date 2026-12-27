package com.kja.migboard.contract;

public record ContractRevision(String documentId,int version,String title,String track,String targetTable,
    String markdown,String sha256,String status,String actor,String changedAt,String note,String owner) {}
