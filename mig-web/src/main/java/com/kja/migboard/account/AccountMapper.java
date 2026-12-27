package com.kja.migboard.account;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AccountMapper {
    AccountRecord find(@Param("id") long id);
    AccountRecord byUsername(@Param("username") String username);
    List<AccountRecord> businessAccounts();
    List<AccountRecord> legacyAccounts();
    void enforceInsertRoles();
    void enforceUpdateRoles();
    int retireLegacy(@Param("id") long id,@Param("at") String at);
    boolean reserved(@Param("username") String username);
    boolean usernameReserved(@Param("username") String username);
    long insert(@Param("username") String username,@Param("displayName") String displayName,
        @Param("hash") String hash,@Param("role") String role,@Param("at") String at);
    void reserve(@Param("username") String username,@Param("id") long id);
    int update(@Param("id") long id,@Param("input") AccountService.Update input,
        @Param("hash") String hash,@Param("at") String at);
    int delete(@Param("id") long id,@Param("version") int version,@Param("at") String at);
    void audit(@Param("id") long id,@Param("action") String action,@Param("actor") String actor,
        @Param("detail") String detail,@Param("at") String at);
    List<Map<String,Object>> history(@Param("id") long id);
}
