package com.kja.migboard.account;

import java.time.Instant;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Order(-100)
public class AccountBootstrap implements ApplicationRunner {
    private final AccountMapper mapper;
    private final BCryptPasswordEncoder encoder;
    private final Environment environment;
    public AccountBootstrap(AccountMapper mapper,BCryptPasswordEncoder encoder,Environment environment) { this.mapper=mapper; this.encoder=encoder; this.environment=environment; }
    @Override @Transactional public void run(ApplicationArguments args) {
        mapper.enforceInsertRoles(); mapper.enforceUpdateRoles();
        seed("admin","관리자","ADMIN"); seed("business","업무 담당자","BUSINESS");
        for(var legacy:mapper.legacyAccounts()) {
            String at=Instant.now().toString();
            mapper.retireLegacy(legacy.id(),at);
            if(!mapper.usernameReserved(legacy.username())) mapper.reserve(legacy.username(),legacy.id());
            mapper.audit(legacy.id(),"ROLE_RETIRE","system","DA/ETL 기능을 관리자 계정으로 통합, 기존 로그인 종료",at);
        }
    }
    private void seed(String username,String name,String role) {
        if(mapper.byUsername(username)!=null) return;
        if(mapper.usernameReserved(username)) return;
        String password=environment.getProperty("MIGBOARD_"+username.toUpperCase(java.util.Locale.ROOT)+"_PASSWORD","");
        if(password.isBlank()) {
            password=UUID.randomUUID().toString();
            LoggerFactory.getLogger(AccountBootstrap.class).info("Local demo login: {} / {} (initial account only)",username,password);
        }
        String at=Instant.now().toString();
        long id=mapper.insert(username,name,encoder.encode(password),role,at);
        mapper.reserve(username,id); mapper.audit(id,"BOOTSTRAP","system","최초 계정 생성",at);
    }
}
