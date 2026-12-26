package com.kja.migboard.account;

import org.springframework.security.core.userdetails.*;
import org.springframework.stereotype.Service;

@Service
public class AccountAuthentication implements UserDetailsService {
    private final AccountMapper mapper;
    public AccountAuthentication(AccountMapper mapper) { this.mapper=mapper; }
    @Override public UserDetails loadUserByUsername(String username) {
        var account=mapper.byUsername(username);
        if(account==null || account.deletedAt()!=null || !java.util.Set.of("ADMIN","BUSINESS").contains(account.role())) throw new UsernameNotFoundException("계정이 없습니다.");
        return new AccountPrincipal(account);
    }
}
