package com.kja.migboard.etl;

import java.util.List;

/** Dedicated sandbox mapper, excluded from the application datasource scan. */
public interface OracleSandboxMapper {
    void readOnly();
    void lockTarget();
    List<OracleSandbox.Account> accounts();
    int count();
    void insert(OracleSandbox.Account account);
}
