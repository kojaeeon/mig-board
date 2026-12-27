package com.kja.migboard.account;

public record AccountRecord(long id,String username,String ownerKey,String displayName,String passwordHash,
    String role,boolean enabled,int version,String createdAt,String updatedAt,String deletedAt) {}
