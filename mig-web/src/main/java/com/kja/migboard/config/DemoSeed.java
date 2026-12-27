package com.kja.migboard.config;
import com.kja.migboard.mapping.*;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="mig.demo-seed",havingValue="true")
public class DemoSeed implements CommandLineRunner {
    private final MappingService service;
    public DemoSeed(MappingService service){this.service=service;}
    public void run(String... args) {
        if(!service.list().isEmpty()) return;
        var a=service.create(new MappingInput("ORACLE_TIBERO","LEGACY_ACCOUNT","ACCT_NO","ACCOUNT","ACCT_NO","계좌번호","문자열 보존(앞자리 0 포함)"),"business");
        a=service.submit(a.id(),a.version(),"business"); service.review(a.id(),a.version(),"admin",true,"길이 및 문자 타입 일치");
        var b=service.create(new MappingInput("ORACLE_TIBERO","LEGACY_SALES","ST_CD","SALES","STATUS_CD","영업 상태","A → 01, S → 02; 미정의 값은 검토"),"business");
        service.submit(b.id(),b.version(),"business");
        service.create(new MappingInput("TIBERO_UPGRADE","SALES_HIST","AMOUNT","SALES_HIST","AMOUNT","영업 금액","NUMBER(18,2) 정밀도 보존"),"business");
    }
}
