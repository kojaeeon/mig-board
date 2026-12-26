package com.kja.migboard.etl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kja.migboard.mapping.Mapping;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.*;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Executes only fixed local Oracle Free training schemas, never arbitrary profiles. */
@Component
public class OracleSandbox {
    public static final String GROUP="oracle-free-local";
    public static final List<String> COLUMNS=List.of("ACCT_NO","CUSTOMER_NAME","BALANCE","OPENED_AT","NOTE");
    public record Account(String acctNo,String customerName,String balance,String openedAt,String note) {}
    public record Snapshot(List<Account> source,List<Account> target) {}
    private final boolean enabled;
    private final String url,sourcePassword,targetPassword;
    private final ObjectMapper json;
    public OracleSandbox(@Value("${mig.oracle-sandbox.enabled:false}") boolean enabled,
        @Value("${mig.oracle-sandbox.url:jdbc:oracle:thin:@//127.0.0.1:1521/FREEPDB1}") String url,
        @Value("${MIG_ORACLE_SOURCE_PASSWORD:}") String sourcePassword,
        @Value("${MIG_ORACLE_TARGET_PASSWORD:}") String targetPassword,ObjectMapper json) {
        this.enabled=enabled; this.url=url; this.sourcePassword=sourcePassword; this.targetPassword=targetPassword; this.json=json;
        if(!url.matches("jdbc:oracle:thin:@//(?:127\\.0\\.0\\.1|localhost):[0-9]{1,5}/FREEPDB1"))
            throw new IllegalArgumentException("Oracle 실습은 로컬 FREEPDB1만 지원합니다.");
    }
    public boolean enabled() { return enabled; }
    public String url() { return url; }
    private void requireConfigured() {
        if(!enabled || sourcePassword.isBlank() || targetPassword.isBlank())
            throw EtlService.bad("Oracle 실습 환경이 준비되지 않았습니다. 설치 및 실습 시작 스크립트를 실행하세요.");
    }
    public boolean matches(Map<String,Object> source,Map<String,Object> target,List<Mapping> mappings) {
        return GROUP.equals(source.get("demo_group")) && GROUP.equals(target.get("demo_group"))
            && "source".equals(source.get("demo_role")) && "target".equals(target.get("demo_role"))
            && "ORACLE".equals(source.get("db_type")) && "ORACLE".equals(target.get("db_type"))
            && "JDBC".equals(source.get("protocol")) && "JDBC".equals(target.get("protocol"))
            && url.equals(source.get("endpoint")) && url.equals(target.get("endpoint"))
            && "MIG_SOURCE".equals(source.get("username")) && "MIG_TARGET".equals(target.get("username"))
            && mappings.size()==COLUMNS.size() && mappings.stream().allMatch(OracleSandbox::fixture)
            && mappings.stream().map(Mapping::sourceColumn).collect(java.util.stream.Collectors.toSet()).equals(new HashSet<>(COLUMNS));
    }
    public static boolean fixture(Mapping m) {
        return m.owner().equals("oracle-fixture") && m.track().equals("ORACLE_TIBERO") && m.status().equals("APPROVED")
            && m.sourceTable().equals("MIG_SOURCE.MIG_ACCOUNT") && m.targetTable().equals("MIG_TARGET.MIG_ACCOUNT")
            && COLUMNS.contains(m.sourceColumn()) && m.sourceColumn().equals(m.targetColumn())
            && m.transformRule().equals("Oracle Free 실습 · 값 그대로 복사");
    }
    private SqlSession open(boolean source,ExecutorType executor) {
        requireConfigured();
        var ds=new UnpooledDataSource("oracle.jdbc.OracleDriver",url,source?"MIG_SOURCE":"MIG_TARGET",source?sourcePassword:targetPassword);
        var properties=new Properties(); properties.setProperty("oracle.net.CONNECT_TIMEOUT","5000");
        properties.setProperty("oracle.jdbc.ReadTimeout","15000"); ds.setDriverProperties(properties);
        var config=new Configuration(new Environment("oracle-sandbox",new JdbcTransactionFactory(),ds));
        config.setLocalCacheScope(LocalCacheScope.STATEMENT); config.setDefaultStatementTimeout(15);
        String resource="mapper/oracle/OracleSandboxMapper.xml";
        try(var xml=new ClassPathResource(resource).getInputStream()) {
            new XMLMapperBuilder(xml,config,resource,config.getSqlFragments()).parse();
            var session=new SqlSessionFactoryBuilder().build(config).openSession(executor,false);
            try { if(source) session.getMapper(OracleSandboxMapper.class).readOnly(); return session; }
            catch(RuntimeException e) { session.close(); throw e; }
        } catch(IOException e) { throw new IllegalStateException("Oracle 실습 매퍼 로드 실패",e); }
    }
    private List<Account> rows(SqlSession session) {
        var rows=session.getMapper(OracleSandboxMapper.class).accounts();
        if(rows.size()>500) throw EtlService.bad("Oracle 실습은 최대 500건을 지원합니다.");
        return rows;
    }
    public Snapshot snapshot() {
        try(var source=open(true,ExecutorType.SIMPLE);var target=open(false,ExecutorType.SIMPLE)) {
            target.getMapper(OracleSandboxMapper.class).readOnly();
            return new Snapshot(rows(source),rows(target));
        }
    }
    public int copy(int batchSize) {
        try(var source=open(true,ExecutorType.SIMPLE);var target=open(false,ExecutorType.BATCH)) {
            var mapper=target.getMapper(OracleSandboxMapper.class);
            mapper.lockTarget(); target.flushStatements();
            var accounts=rows(source);
            if(accounts.isEmpty() || mapper.count()!=0) throw EtlService.bad("원본이 비었거나 대상에 데이터가 있습니다. 대상 초기화 후 다시 점검하세요.");
            try {
                int n=0;
                for(var account:accounts) { mapper.insert(account); if(++n%batchSize==0) target.flushStatements(); }
                target.flushStatements(); target.commit(); return accounts.size();
            } catch(RuntimeException e) { target.rollback(); throw e; }
        }
    }
    public EtlService.Comparison compare(long id) {
        var snapshot=snapshot();
        var source=new TreeMap<String,Account>(); var target=new TreeMap<String,Account>();
        snapshot.source().forEach(a->source.put(a.acctNo(),a)); snapshot.target().forEach(a->target.put(a.acctNo(),a));
        var keys=new TreeSet<>(source.keySet()); keys.addAll(target.keySet());
        int matched=0,sourceOnly=0,targetOnly=0,different=0;
        var rows=new ArrayList<EtlService.ComparisonRow>();
        for(var key:keys) {
            var a=source.get(key); var b=target.get(key); String status;
            if(a==null) { status="TARGET_ONLY"; targetOnly++; }
            else if(b==null) { status="SOURCE_ONLY"; sourceOnly++; }
            else if(a.equals(b)) { status="MATCH"; matched++; }
            else { status="VALUE_MISMATCH"; different++; }
            rows.add(new EtlService.ComparisonRow(key,a==null?null:serialize(a),b==null?null:serialize(b),status));
        }
        return new EtlService.Comparison(id,java.time.Instant.now().toString(),source.size(),target.size(),matched,
            sourceOnly,targetOnly,rows,different,checksum(snapshot.source()),checksum(snapshot.target()));
    }
    private String serialize(Object value) {
        try { return json.writeValueAsString(value); } catch(IOException e) { throw new IllegalStateException(e); }
    }
    private String checksum(List<Account> accounts) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(serialize(accounts).getBytes(StandardCharsets.UTF_8))); }
        catch(java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
