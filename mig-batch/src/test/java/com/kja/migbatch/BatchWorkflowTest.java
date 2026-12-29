package com.kja.migbatch;

import com.kja.migcommon.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BatchWorkflowTest {
    @TempDir Path dir;
    record Fixture(String source,String target,Map<String,String> env,Path bundle,Path pub,Path work){}
    Fixture prepare(boolean bad,boolean targetConstraint)throws Exception{
        String md=Files.readString(Path.of("../examples/02_oracle_to_tibero_TB_SALES.md"));
        Path keys=dir.resolve("keys");ApprovalBundle.generateKeys(keys);
        byte[] signed=ApprovalBundle.sign(new ApprovalBundle.Approved(UUID.randomUUID().toString(),3,"admin",Instant.now().toString(),ApprovalBundle.mdHash(md),md),ApprovalBundle.privateKey(keys.resolve("approval-private.key")));
        Path b=dir.resolve("approved.json");Files.write(b,signed);
        String source="jdbc:h2:file:"+dir.resolve("source")+";MODE=Oracle";
        String target="jdbc:h2:file:"+dir.resolve("target")+";MODE=Oracle";
        sql(source,"CREATE SCHEMA LEGACY_SALES","CREATE TABLE LEGACY_SALES.SALES(SALE_ID VARCHAR2(12) PRIMARY KEY,SALE_DT DATE NOT NULL,SALE_AMT NUMBER(15,2) NOT NULL,ST_CD VARCHAR2(1),MEMO VARCHAR2(200),OLD_FLAG VARCHAR2(1))",
            "INSERT INTO LEGACY_SALES.SALES VALUES('000000000001',TIMESTAMP '2026-01-01 01:02:03',100.25,'A','한글','Y')",
            "INSERT INTO LEGACY_SALES.SALES VALUES('000000000002',TIMESTAMP '2026-01-01 23:59:58',200.75,'"+(bad?"X":"S")+"',NULL,NULL)","CREATE INDEX LEGACY_SALES.IX_SALES_DT ON LEGACY_SALES.SALES(SALE_DT)");
        sql(target,"CREATE SCHEMA NEW_SALES","CREATE TABLE NEW_SALES.TB_SALES(SALES_NO VARCHAR2(12) PRIMARY KEY,SALES_DTM DATE NOT NULL,AMOUNT NUMBER(18,2) NOT NULL,STATUS_CD VARCHAR2(2) NOT NULL,REMARK VARCHAR2(400),MIG_TS TIMESTAMP(6) NOT NULL,CONSTRAINT CK_TB_SALES_STATUS CHECK (STATUS_CD IN ('01','02','03'))"+(targetConstraint?",CONSTRAINT TEST_REJECT CHECK (AMOUNT<200)":"")+")","CREATE INDEX NEW_SALES.IX_TB_SALES_DTM ON NEW_SALES.TB_SALES(SALES_DTM)");
        Map<String,String> env=new HashMap<>();
        env.put("MIG_ORACLE_OLD_URL",source);env.put("MIG_ORACLE_OLD_USER","sa");env.put("MIG_ORACLE_OLD_PASSWORD","");
        env.put("MIG_TIBERO_NEW_URL",target);env.put("MIG_TIBERO_NEW_USER","sa");env.put("MIG_TIBERO_NEW_PASSWORD","");
        env.put("MIG_BATCH_CHUNK","1");
        Path evidenceKeys=dir.resolve("evidence-keys");ApprovalBundle.generateKeys(evidenceKeys);
        env.put("MIG_BATCH_EVIDENCE_PRIVATE_KEY",evidenceKeys.resolve("approval-private.key").toString());
        return new Fixture(source,target,env,b,keys.resolve("approval-public.key"),dir.resolve("work"));
    }
    static void sql(String url,String... commands)throws Exception{
        try(Connection c=DriverManager.getConnection(url,"sa","");Statement s=c.createStatement()){for(String q:commands)s.execute(q);}
    }
    static long count(String url)throws Exception{
        try(Connection c=DriverManager.getConnection(url,"sa","");Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT COUNT(*) FROM NEW_SALES.TB_SALES")){r.next();return r.getLong(1);}
    }
    int invoke(Fixture f,String mode,String... extra)throws Exception{
        List<String> args=new ArrayList<>(List.of(mode,f.bundle.toString(),f.pub.toString(),f.work.toString(),"--lab"));
        args.addAll(Arrays.asList(extra));return BatchMain.execute(args.toArray(String[]::new),f.env);
    }
    @Test void checkThenRunWithRealChunkAndReadback()throws Exception{
        var f=prepare(false,false);
        assertEquals(0,invoke(f,"check"));assertEquals(0,count(f.target));
        assertThrows(IllegalArgumentException.class,()->invoke(f,"run"));
        assertEquals(0,invoke(f,"run","--confirm-frozen"));
        assertEquals(2,count(f.target));
        assertEquals(0,invoke(f,"verify"));
        try(Connection c=DriverManager.getConnection(f.target,"sa","");Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT SALES_NO,STATUS_CD,REMARK,AMOUNT,SALES_DTM FROM NEW_SALES.TB_SALES ORDER BY SALES_NO")){
            assertTrue(r.next());assertEquals("000000000001",r.getString(1));assertEquals("01",r.getString(2));assertEquals("한글",r.getString(3));
            assertEquals("100.25",r.getBigDecimal(4).toPlainString());assertEquals(java.time.LocalDateTime.of(2026,1,1,1,2,3),java.time.LocalDateTime.ofInstant(r.getTimestamp(5,JdbcRows.utc()).toInstant(),java.time.ZoneOffset.UTC));
            assertTrue(r.next());assertEquals("02",r.getString(2));assertNull(r.getString(3));
        }
        assertThrows(IllegalArgumentException.class,()->invoke(f,"run","--confirm-frozen","--resume"));
        try(var files=Files.list(f.work)){
            assertTrue(files.filter(p->p.getFileName().toString().startsWith("evidence-")).anyMatch(p->{try{
                var e=ExecutionEvidence.verify(Files.readAllBytes(p),ApprovalBundle.publicKey(dir.resolve("evidence-keys/approval-public.key")));
                return e.status().equals("COMPLETED")&&e.lab()&&e.sourceRows()==2&&e.identicalRows()==2;
            }catch(Exception e){return false;}}));
        }
    }
    @Test void unmappedCodeBlocksBeforeAnyWrite()throws Exception{
        var f=prepare(true,false);
        assertThrows(IllegalArgumentException.class,()->invoke(f,"run","--confirm-frozen"));assertEquals(0,count(f.target));
    }
    @Test void chunkFailureResumeAndFrozenSourceCheck()throws Exception{
        var f=prepare(false,true);
        assertThrows(Exception.class,()->invoke(f,"run","--confirm-frozen"));assertEquals(1,count(f.target));
        sql(f.target,"ALTER TABLE NEW_SALES.TB_SALES DROP CONSTRAINT TEST_REJECT");
        sql(f.source,"UPDATE LEGACY_SALES.SALES SET SALE_AMT=201.00 WHERE SALE_ID='000000000002'");
        assertThrows(IllegalArgumentException.class,()->invoke(f,"run","--confirm-frozen","--resume"));assertEquals(1,count(f.target));
        sql(f.source,"UPDATE LEGACY_SALES.SALES SET SALE_AMT=200.75 WHERE SALE_ID='000000000002'");
        assertEquals(0,invoke(f,"run","--confirm-frozen","--resume"));assertEquals(2,count(f.target));
    }
    @Test void nonemptyTargetIsBlocked()throws Exception{
        var f=prepare(false,false);
        sql(f.target,"INSERT INTO NEW_SALES.TB_SALES VALUES('OTHER',TIMESTAMP '2026-01-01 00:00:00',1,'01',NULL,TIMESTAMP '2027-01-18 00:00:00')");
        assertThrows(IllegalArgumentException.class,()->invoke(f,"run","--confirm-frozen"));assertEquals(1,count(f.target));
    }
    @Test void tiberoUpgradeRetainsTimestampScaleAndNull()throws Exception{
        String md=Files.readString(Path.of("../examples/01_tibero_to_tibero_SALES_HIST.md"));
        Path keys=dir.resolve("keys");ApprovalBundle.generateKeys(keys);
        Path b=dir.resolve("approved.json");
        Files.write(b,ApprovalBundle.sign(new ApprovalBundle.Approved(UUID.randomUUID().toString(),3,"admin",Instant.now().toString(),ApprovalBundle.mdHash(md),md),ApprovalBundle.privateKey(keys.resolve("approval-private.key"))));
        String source="jdbc:h2:file:"+dir.resolve("source")+";MODE=Oracle", target="jdbc:h2:file:"+dir.resolve("target")+";MODE=Oracle";
        String cols="(SALE_ID VARCHAR2(12) PRIMARY KEY, SALE_DT DATE NOT NULL, SALE_AMT NUMBER(18,2) NOT NULL,ST_CD VARCHAR2(1) NOT NULL,MEMO VARCHAR2(200),UPD_TS TIMESTAMP(6))";
        sql(source,"CREATE SCHEMA SRC_SALES","CREATE TABLE SRC_SALES.SALES_HIST"+cols,"CREATE INDEX SRC_SALES.IX_SALES_HIST_DT ON SRC_SALES.SALES_HIST(SALE_DT)",
            "INSERT INTO SRC_SALES.SALES_HIST VALUES('000000000001',TIMESTAMP '2026-01-01 12:01:02',-100.25,'A',NULL,TIMESTAMP '2026-01-01 01:00:00.123456')");
        sql(target,"CREATE SCHEMA TGT_SALES","CREATE TABLE TGT_SALES.SALES_HIST"+cols,"CREATE INDEX TGT_SALES.IX_SALES_HIST_DT ON TGT_SALES.SALES_HIST(SALE_DT)");
        Map<String,String> env=Map.of("MIG_TIBERO_OLD_URL",source,"MIG_TIBERO_OLD_USER","sa","MIG_TIBERO_OLD_PASSWORD","","MIG_TIBERO_NEW_URL",target,"MIG_TIBERO_NEW_USER","sa","MIG_TIBERO_NEW_PASSWORD","");
        assertEquals(0,invoke(new Fixture(source,target,env,b,keys.resolve("approval-public.key"),dir.resolve("work")),"run","--confirm-frozen"));
        try(Connection c=DriverManager.getConnection(target,"sa","");Statement st=c.createStatement();ResultSet r=st.executeQuery("SELECT UPD_TS,MEMO,SALE_AMT FROM TGT_SALES.SALES_HIST")){
            assertTrue(r.next());assertEquals(123456000,r.getTimestamp(1).getNanos());assertNull(r.getString(2));assertEquals("-100.25",r.getBigDecimal(3).toPlainString());assertFalse(r.next());
        }
    }

    @Test void orderedSetFailureThenResumeWithoutDuplicateWrites()throws Exception{
        var f=prepare(false,true);
        Path tt=dir.resolve("tt");LabFixtures.create(tt,"tibero-tibero");
        String ttMd=Files.readString(Path.of("../examples/01_tibero_to_tibero_SALES_HIST.md")).replace("profile: TIBERO_NEW","profile: TIBERO_NEW_TT");
        var ttApproved=new ApprovalBundle.Approved(UUID.randomUUID().toString(),3,"admin",Instant.now().toString(),ApprovalBundle.mdHash(ttMd),ttMd);
        var otApproved=ApprovalBundle.verify(Files.readAllBytes(f.bundle),ApprovalBundle.publicKey(f.pub));
        CutoverPlan plan=new CutoverPlan(UUID.randomUUID().toString(),"ordered lab","admin",Instant.now().toString(),List.of(ttApproved,otApproved));
        Path bundle=dir.resolve("cutover.json");
        Files.write(bundle,plan.sign(ApprovalBundle.privateKey(dir.resolve("keys/approval-private.key"))));
        var env=new HashMap<>(f.env);
        String ttSource="jdbc:h2:file:"+tt.resolve("source")+";MODE=Oracle",ttTarget="jdbc:h2:file:"+tt.resolve("target")+";MODE=Oracle";
        env.putAll(Map.of("MIG_TIBERO_OLD_URL",ttSource,"MIG_TIBERO_OLD_USER","sa","MIG_TIBERO_OLD_PASSWORD","mig-lab-only",
            "MIG_TIBERO_NEW_TT_URL",ttTarget,"MIG_TIBERO_NEW_TT_USER","sa","MIG_TIBERO_NEW_TT_PASSWORD","mig-lab-only"));
        Path work=dir.resolve("set-work");
        assertThrows(Exception.class,()->BatchMain.execute(new String[]{"run-set",bundle.toString(),f.pub.toString(),work.toString(),"--lab","--confirm-frozen"},env));
        try(Connection c=DriverManager.getConnection(ttTarget,"sa","mig-lab-only");Statement st=c.createStatement();ResultSet r=st.executeQuery("SELECT COUNT(*) FROM TGT_SALES.SALES_HIST")){r.next();assertEquals(2,r.getLong(1));}
        assertEquals(1,count(f.target));
        sql(f.target,"ALTER TABLE NEW_SALES.TB_SALES DROP CONSTRAINT TEST_REJECT");
        sql(f.source,"UPDATE LEGACY_SALES.SALES SET SALE_AMT=201.00 WHERE SALE_ID='000000000002'");
        assertThrows(Exception.class,()->BatchMain.execute(new String[]{"run-set",bundle.toString(),f.pub.toString(),work.toString(),"--lab","--confirm-frozen","--resume"},env));
        assertEquals(1,count(f.target));
        sql(f.source,"UPDATE LEGACY_SALES.SALES SET SALE_AMT=200.75 WHERE SALE_ID='000000000002'");
        assertEquals(0,BatchMain.execute(new String[]{"run-set",bundle.toString(),f.pub.toString(),work.toString(),"--lab","--confirm-frozen","--resume"},env));
        assertEquals(2,count(f.target));
        assertEquals(0,BatchMain.execute(new String[]{"verify-set",bundle.toString(),f.pub.toString(),work.toString(),"--lab"},env));
        assertTrue(Files.readString(work.resolve("cutover.state.json")).contains("COMPLETED"));
    }

    Fixture prepareAdvanced()throws Exception{
        String md=Files.readString(Path.of("../examples/03_oracle_to_tibero_COLUMN_TRANSFORM.md"));
        Path keys=dir.resolve("keys");ApprovalBundle.generateKeys(keys);
        Path b=dir.resolve("advanced.json");
        Files.write(b,ApprovalBundle.sign(new ApprovalBundle.Approved(UUID.randomUUID().toString(),3,"admin",Instant.now().toString(),ApprovalBundle.mdHash(md),md),ApprovalBundle.privateKey(keys.resolve("approval-private.key"))));
        Path lab=dir.resolve("advanced-lab");LabFixtures.create(lab,"column-transform");
        String source="jdbc:h2:file:"+lab.resolve("source")+";MODE=Oracle",target="jdbc:h2:file:"+lab.resolve("target")+";MODE=Oracle";
        Map<String,String> env=Map.of("MIG_ORACLE_CONTACT_URL",source,"MIG_ORACLE_CONTACT_USER","sa","MIG_ORACLE_CONTACT_PASSWORD","mig-lab-only","MIG_TIBERO_CONTACT_URL",target,"MIG_TIBERO_CONTACT_USER","sa","MIG_TIBERO_CONTACT_PASSWORD","mig-lab-only","MIG_BATCH_CHUNK","1");
        return new Fixture(source,target,env,b,keys.resolve("approval-public.key"),dir.resolve("work"));
    }
    @Test void advancedChunkTransformsBothDirectionsAndExactValues()throws Exception{
        Fixture f=prepareAdvanced();
        assertEquals(0,invoke(f,"check"));assertEquals(0,invoke(f,"run","--confirm-frozen"));assertEquals(0,invoke(f,"verify"));
        try(Connection c=DriverManager.getConnection(f.target,"sa","mig-lab-only");Statement st=c.createStatement();ResultSet r=st.executeQuery("SELECT SALE_ID,PHONE_NO,REGION,BRANCH_NO,GROSS_AMT,STATUS_CD,MEMO,USE_YN FROM NEW_SALES.TB_CONTACTS ORDER BY SALE_ID")){
            assertTrue(r.next());assertEquals("000000000001",r.getString(1));assertEquals("02-12345678",r.getString(2));assertEquals("SEOUL",r.getString(3));assertEquals("001",r.getString(4));assertEquals("110.28",r.getBigDecimal(5).toPlainString());assertEquals("01",r.getString(6));assertEquals("한글",r.getString(7));assertEquals("Y",r.getString(8));
            assertTrue(r.next());assertNull(r.getString(7));assertEquals("02",r.getString(6));
            assertTrue(r.next());assertEquals("-33.00",r.getBigDecimal(5).toPlainString());assertEquals("02-00000001",r.getString(2));assertFalse(r.next());
        }
    }
    @Test void advancedInvalidSplitBlocksBeforeWrites()throws Exception{
        Fixture f=prepareAdvanced();
        try(Connection c=DriverManager.getConnection(f.source,"sa","mig-lab-only");Statement st=c.createStatement()){
            st.executeUpdate("UPDATE LEGACY_SALES.CONTACTS SET BRANCH_PATH='SEOUL/001/EXTRA' WHERE SALE_ID='000000000003'");
        }
        assertThrows(IllegalArgumentException.class,()->invoke(f,"run","--confirm-frozen"));
        try(Connection c=DriverManager.getConnection(f.target,"sa","mig-lab-only");Statement st=c.createStatement();ResultSet r=st.executeQuery("SELECT COUNT(*) FROM NEW_SALES.TB_CONTACTS")){assertTrue(r.next());assertEquals(0,r.getLong(1));}
    }

    @Test void ddlVerifiesSignatureAndNeverOverwritesOrConnects()throws Exception{
        var f=prepare(false,false);
        Path out=dir.resolve("target.sql");
        assertEquals(0,BatchMain.execute(new String[]{"ddl",f.bundle.toString(),f.pub.toString(),out.toString()},Map.of()));
        String ddl=Files.readString(out);
        assertTrue(ddl.contains("CREATE TABLE NEW_SALES.TB_SALES"));assertTrue(ddl.contains("SHA-256"));assertEquals(0,count(f.target));
        assertThrows(IllegalArgumentException.class,()->BatchMain.execute(new String[]{"ddl",f.bundle.toString(),f.pub.toString(),out.toString()},Map.of()));
        assertEquals(ddl,Files.readString(out));
        Path forged=dir.resolve("forged.json");Files.writeString(forged,"{}");
        Path invalid=dir.resolve("forged.sql");
        assertThrows(Exception.class,()->BatchMain.execute(new String[]{"ddl",forged.toString(),f.pub.toString(),invalid.toString()},Map.of()));
        assertFalse(Files.exists(invalid));
    }

}
