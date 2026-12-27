package com.kja.migboard.account;

import org.springframework.security.core.userdetails.User;

public class AccountPrincipal extends User {
    private final long accountId;
    private final int accountVersion;
    private final String ownerKey;
    public AccountPrincipal(AccountRecord account) {
        super(account.username(),account.passwordHash(),account.enabled(),true,true,account.deletedAt()==null,
            java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_"+account.role())));
        accountId=account.id(); accountVersion=account.version(); ownerKey=account.ownerKey();
    }
    public long accountId() { return accountId; }
    public int accountVersion() { return accountVersion; }
    public String ownerKey() { return ownerKey; }
}
