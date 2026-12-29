package com.kja.migbatch;

import java.nio.file.*;
import java.sql.*;
import java.util.*;
import static com.kja.migcommon.MappingSpec.require;

/** Creates only new, local synthetic H2 files. No database service or vendor license required. */
final class LabFixtures {
    static void create(Path directory,String track)throws Exception{
        require(Set.of("oracle-tibero","tibero-tibero","column-transform").contains(track),"실습 종류: oracle-tibero | tibero-tibero | column-transform");
        Path dir=directory.toAbsolutePath().normalize();
        require(!Files.exists(dir),"실습은 새로운 폴더만 허용합니다");
        require(!dir.toString().contains(";")&&!dir.toString().contains("\n")&&!dir.toString().contains("\r"),"실습 경로 형식 오류");
        Files.createDirectories(dir.getParent());Files.createDirectory(dir);
        String source="jdbc:h2:file:"+dir.resolve("source")+";MODE=Oracle";
        String target="jdbc:h2:file:"+dir.resolve("target")+";MODE=Oracle";
        String sourceProfile;String targetProfile="TIBERO_NEW";
        if(track.equals("oracle-tibero")){
            sourceProfile="ORACLE_OLD";
            execute(source,"CREATE SCHEMA LEGACY_SALES","CREATE TABLE LEGACY_SALES.SALES(SALE_ID VARCHAR2(12) PRIMARY KEY,SALE_DT DATE NOT NULL,SALE_AMT NUMBER(15,2) NOT NULL,ST_CD VARCHAR2(1),MEMO VARCHAR2(200),OLD_FLAG VARCHAR2(1))",
                "CREATE INDEX LEGACY_SALES.IX_SALES_DT ON LEGACY_SALES.SALES(SALE_DT)",
                "INSERT INTO LEGACY_SALES.SALES VALUES('000000000001',TIMESTAMP '2026-01-01 01:02:03',100.25,'A','한글 예제','Y')",
                "INSERT INTO LEGACY_SALES.SALES VALUES('000000000002',TIMESTAMP '2026-01-01 23:59:58',200.75,'S',NULL,NULL)",
                "INSERT INTO LEGACY_SALES.SALES VALUES('000000000003',TIMESTAMP '2026-01-02 09:00:00',-30.00,'C','정정',NULL)");
            execute(target,"CREATE SCHEMA NEW_SALES","CREATE TABLE NEW_SALES.TB_SALES(SALES_NO VARCHAR2(12) PRIMARY KEY,SALES_DTM DATE NOT NULL,AMOUNT NUMBER(18,2) NOT NULL,STATUS_CD VARCHAR2(2) NOT NULL,REMARK VARCHAR2(400),MIG_TS TIMESTAMP(6) NOT NULL,CONSTRAINT CK_TB_SALES_STATUS CHECK(STATUS_CD IN ('01','02','03')))",
                "CREATE INDEX NEW_SALES.IX_TB_SALES_DTM ON NEW_SALES.TB_SALES(SALES_DTM)");
        }else if(track.equals("column-transform")){
            sourceProfile="ORACLE_CONTACT";targetProfile="TIBERO_CONTACT";
            execute(source,"CREATE SCHEMA LEGACY_SALES","CREATE TABLE LEGACY_SALES.CONTACTS(SALE_ID VARCHAR2(12) PRIMARY KEY,SALE_DT DATE NOT NULL,TEL_AREA VARCHAR2(3) NOT NULL,TEL_LOCAL VARCHAR2(9) NOT NULL,BRANCH_PATH VARCHAR2(20) NOT NULL,NET_AMT NUMBER(15,2) NOT NULL,TAX_AMT NUMBER(15,2) NOT NULL,ST_CD VARCHAR2(1) NOT NULL,MEMO VARCHAR2(400),OLD_FLAG VARCHAR2(1))",
                "INSERT INTO LEGACY_SALES.CONTACTS VALUES('000000000001',TIMESTAMP '2026-01-01 01:02:03','02','12345678','SEOUL/001',100.25,10.03,'A','한글',NULL)",
                "INSERT INTO LEGACY_SALES.CONTACTS VALUES('000000000002',TIMESTAMP '2026-01-02 03:04:05','031','1234567','GG/002',200.75,20.08,'S',NULL,'Y')",
                "INSERT INTO LEGACY_SALES.CONTACTS VALUES('000000000003',TIMESTAMP '2026-01-03 06:07:08','02','00000001','SEOUL/003',-30.00,-3.00,'C','정정',NULL)");
            execute(target,"CREATE SCHEMA NEW_SALES","CREATE TABLE NEW_SALES.TB_CONTACTS(SALE_ID VARCHAR2(12) PRIMARY KEY,SALE_DT DATE NOT NULL,PHONE_NO VARCHAR2(20) NOT NULL,REGION VARCHAR2(10) NOT NULL,BRANCH_NO VARCHAR2(10) NOT NULL,GROSS_AMT NUMBER(18,2) NOT NULL,STATUS_CD VARCHAR2(2) NOT NULL,MEMO VARCHAR2(400),USE_YN VARCHAR2(1) NOT NULL)");
        }else{
            sourceProfile="TIBERO_OLD";
            String columns="(SALE_ID VARCHAR2(12) PRIMARY KEY, SALE_DT DATE NOT NULL, SALE_AMT NUMBER(18,2) NOT NULL,ST_CD VARCHAR2(1) NOT NULL,MEMO VARCHAR2(200),UPD_TS TIMESTAMP(6))";
            execute(source,"CREATE SCHEMA SRC_SALES","CREATE TABLE SRC_SALES.SALES_HIST"+columns,"CREATE INDEX SRC_SALES.IX_SALES_HIST_DT ON SRC_SALES.SALES_HIST(SALE_DT)",
                "INSERT INTO SRC_SALES.SALES_HIST VALUES('000000000001',TIMESTAMP '2026-01-01 12:01:02',100.25,'A','한글 예제',TIMESTAMP '2026-01-01 01:00:00.123456')",
                "INSERT INTO SRC_SALES.SALES_HIST VALUES('000000000002',TIMESTAMP '2026-01-01 13:01:02',200.75,'S',NULL,NULL)");
            execute(target,"CREATE SCHEMA TGT_SALES","CREATE TABLE TGT_SALES.SALES_HIST"+columns,"CREATE INDEX TGT_SALES.IX_SALES_HIST_DT ON TGT_SALES.SALES_HIST(SALE_DT)");
        }
        StringBuilder instructions=new StringBuilder("# 아래 환경 변수 명령은 PowerShell 콘솔에 직접 입력합니다. 실행 정책 변경 불필요.\n");
        Map<String,String> profiles=new LinkedHashMap<>();profiles.put(sourceProfile,source);profiles.put(targetProfile,target);
        for(var p:profiles.entrySet()){
            instructions.append("$env:MIG_").append(p.getKey()).append("_URL = '").append(p.getValue().replace("'","''")).append("'\n");
            instructions.append("$env:MIG_").append(p.getKey()).append("_USER = 'sa'\n");
            instructions.append("$env:MIG_").append(p.getKey()).append("_PASSWORD = ''\n");
        }
        // Windows PowerShell removes empty environment variables. Use a known nonempty LAB password instead.
        // The actual H2 password is changed before the connection is closed.
        for(String url:profiles.values())execute(url,"ALTER USER SA SET PASSWORD 'mig-lab-only'");
        String commands=instructions.toString().replace("_PASSWORD = ''","_PASSWORD = 'mig-lab-only'");
        Files.writeString(dir.resolve("lab-env.txt"),commands,StandardOpenOption.CREATE_NEW);
        System.out.println("합성 실습 DB 생성 완료. lab-env.txt의 환경변수를 적용하고 --lab으로 실행하세요.");
    }
    private static void execute(String url,String... sql)throws SQLException{
        try(Connection c=DriverManager.getConnection(url,"sa","");Statement s=c.createStatement()){for(String q:sql)s.execute(q);}
    }
}
