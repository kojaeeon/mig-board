package com.kja.migboard.etl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kja.migboard.mapping.Mapping;
import com.kja.migboard.mapping.MappingInput;
import com.kja.migboard.mapping.MappingService;
import jakarta.validation.constraints.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSession;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class EtlService {
    public record ConnectionInput(@NotBlank @Size(max=100) String name,
        @NotBlank @Pattern(regexp="JDBC|ODBC") String protocol,
        @NotBlank @Pattern(regexp="ORACLE|TIBERO|SQLITE") String dbType,
        @Size(max=500) String endpoint, @Size(max=200) String driver,
        @Size(max=100) String username, @Pattern(regexp="[A-Z0-9_]{0,100}") String credentialRef,
        @Size(max=253) @Pattern(regexp="[A-Za-z0-9.\\-:\\[\\]]*") String host,
        @Min(1) @Max(65535) Integer port, @Size(max=400) String database,
        @Pattern(regexp="SERVICE|SID") String oracleMode) {
        public ConnectionInput(String name,String protocol,String dbType,String endpoint,String driver,String username,String credentialRef) {
            this(name,protocol,dbType,endpoint,driver,username,credentialRef,null,null,null,null);
        }
    }
    public record PlanInput(@NotBlank @Size(max=120) String name,
        @NotBlank @Pattern(regexp="ORACLE_TIBERO|TIBERO_UPGRADE") String track,
        @Positive long sourceId, @Positive long targetId,
        @NotEmpty @Size(max=500) List<@NotNull @Positive Long> mappingIds,
        @Min(1) @Max(100000) int batchSize, @Size(max=2000) String note) {}

    private final EtlMapper mapper;
    private final DemoSqlSessions demoSessions;
    private final OracleSandbox oracle;
    public record ComparisonRow(String key,String sourceValue,String targetValue,String status) {}
    public record Comparison(long planId,String readAt,int sourceCount,int targetCount,
        int matchedCount,int sourceOnlyCount,int targetOnlyCount,List<ComparisonRow> rows,
        int differentCount,String sourceChecksum,String targetChecksum) {
        public Comparison(long planId,String readAt,int sourceCount,int targetCount,int matchedCount,
            int sourceOnlyCount,int targetOnlyCount,List<ComparisonRow> rows) {
            this(planId,readAt,sourceCount,targetCount,matchedCount,sourceOnlyCount,targetOnlyCount,rows,0,null,null);
        }
    }
    private final MappingService mappings;
    private final ObjectMapper json;
    private final Path directory;
    public EtlService(EtlMapper mapper,DemoSqlSessions demoSessions,OracleSandbox oracle,MappingService mappings,ObjectMapper json,
                      @Value("${mig.demo-directory:./data/demo}") String directory) {
        this.mapper=mapper; this.demoSessions=demoSessions; this.oracle=oracle; this.mappings=mappings; this.json=json;
        this.directory=Path.of(directory).toAbsolutePath().normalize();
    }
    public List<Map<String,Object>> connections() {
        var connections=mapper.connections();
        connections.forEach(ConnectionProfiles::describe);
        return connections;
    }
    public List<Map<String,Object>> runs() { return mapper.runs(); }
    public List<Map<String,Object>> plans() {
        var plans=mapper.plans();
        for(var plan:plans) plan.put("mappings",snapshots(plan));
        return plans;
    }
    public synchronized void deletePlan(long id,String actor) {
        getPlan(id);
        if(mapper.deletePlan(id,actor,now())!=1)
            throw conflict("수행 중인 계획은 삭제할 수 없습니다. 수행이 끝난 뒤 다시 시도하세요.");
    }
    public Map<String,Object> connection(ConnectionInput input) {
        input=ConnectionProfiles.normalize(input);
        if(input.protocol().equals("JDBC") && (!input.endpoint().startsWith("jdbc:") || clean(input.driver()).isBlank()))
            throw bad("JDBC URL과 드라이버 클래스를 입력하세요.");
        if(input.endpoint().matches("(?is).*(password|passwd|pwd)\\s*[=:].*"))
            throw bad("연결 정보에는 암호 대신 자격 증명 환경 변수명을 사용하세요.");
        long id=insertConnection(input,"","");
        return endpoint(id);
    }
    private long insertConnection(ConnectionInput input,String group,String role) {
        var normalized=new ConnectionInput(input.name(),input.protocol(),input.dbType(),input.endpoint(),clean(input.driver()),clean(input.username()),clean(input.credentialRef()));
        return mapper.insertConnection(normalized,group,role,now());
    }
    @Transactional
    public Map<String,Object> plan(PlanInput input,String actor) {
        endpoint(input.sourceId()); endpoint(input.targetId());
        if(input.sourceId()==input.targetId()) throw bad("원본과 대상 연결을 다르게 선택하세요.");
        if(new HashSet<>(input.mappingIds()).size()!=input.mappingIds().size()) throw bad("중복 매핑은 선택할 수 없습니다.");
        var selected=input.mappingIds().stream().map(mappings::find).toList();
        if(selected.stream().anyMatch(m -> !m.status().equals("APPROVED") || !m.track().equals(input.track())))
            throw bad("선택한 트랙의 승인 완료 매핑만 계획에 담을 수 있습니다.");
        try {
            var normalized=new PlanInput(input.name(),input.track(),input.sourceId(),input.targetId(),input.mappingIds(),input.batchSize(),clean(input.note()));
            long id=mapper.insertPlan(normalized,json.writeValueAsString(selected),actor,now());
            return getPlan(id);
        } catch(com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    @Transactional
    public synchronized Map<String,Object> demo() {
        String group=UUID.randomUUID().toString();
        try {
            Files.createDirectories(directory);
            try(var source=open(group,"source",ExecutorType.BATCH);var target=open(group,"target",ExecutorType.SIMPLE)) {
                var sourceMapper=source.getMapper(DemoDataMapper.class);
                sourceMapper.createSource();
                source.flushStatements();
                target.getMapper(DemoDataMapper.class).createTarget();
                for(int n=1;n<=12;n++) sourceMapper.insertSource(String.format("%010d",n));
                source.commit(); target.commit();
            }
            long sourceId=insertConnection(new ConnectionInput("SQLite 모의 원본 · "+group.substring(0,8),"JDBC","SQLITE",url(group,"source"),"org.sqlite.JDBC","",""),group,"source");
            long targetId=insertConnection(new ConnectionInput("SQLite 모의 대상 · "+group.substring(0,8),"JDBC","SQLITE",url(group,"target"),"org.sqlite.JDBC","",""),group,"target");
            var fixture=mappings.list().stream().filter(m -> m.status().equals("APPROVED") && fixture(m)).findFirst().orElse(null);
            if(fixture==null) {
                fixture=mappings.create(new MappingInput("ORACLE_TIBERO","DEMO_ACCOUNT_SOURCE","ACCT_NO","DEMO_ACCOUNT_TARGET","ACCT_NO","SQLite 모의 계좌번호","문자열 그대로 복사 · 앞자리 0 보존"),"demo-fixture");
                fixture=mappings.submit(fixture.id(),fixture.version(),"demo-fixture");
                fixture=mappings.review(fixture.id(),fixture.version(),"demo-fixture",true,"SQLite 모의 실습 전용 승인 매핑");
            }
            return Map.of("sourceId",sourceId,"targetId",targetId,"mappingId",fixture.id(),"rows",12);
        } catch(Exception e) { throw new IllegalStateException("SQLite 모의 DB를 준비하지 못했습니다.",e); }
    }
    public Map<String,Object> sandboxStatus() { return Map.of("oracleEnabled",oracle.enabled()); }
    @Transactional
    public synchronized Map<String,Object> oracleDemo() {
        try { oracle.snapshot(); }
        catch(PersistenceException e) { throw bad("Oracle 실습 DB에 접속하지 못했습니다. 설치·스키마·환경 변수를 확인하세요."); }
        long sourceId=insertConnection(new ConnectionInput("Oracle Free 실습 원본","JDBC","ORACLE",oracle.url(),"oracle.jdbc.OracleDriver","MIG_SOURCE","MIG_ORACLE_SOURCE_PASSWORD"),OracleSandbox.GROUP,"source");
        long targetId=insertConnection(new ConnectionInput("Oracle Free 실습 대상","JDBC","ORACLE",oracle.url(),"oracle.jdbc.OracleDriver","MIG_TARGET","MIG_ORACLE_TARGET_PASSWORD"),OracleSandbox.GROUP,"target");
        var ids=new ArrayList<Long>();
        for(String column:OracleSandbox.COLUMNS) {
            var fixture=mappings.list().stream().filter(m->OracleSandbox.fixture(m) && m.sourceColumn().equals(column)).findFirst().orElse(null);
            if(fixture==null) {
                fixture=mappings.create(new MappingInput("ORACLE_TIBERO","MIG_SOURCE.MIG_ACCOUNT",column,"MIG_TARGET.MIG_ACCOUNT",column,
                    "Oracle Free 실습 · "+column,"Oracle Free 실습 · 값 그대로 복사"),"oracle-fixture");
                fixture=mappings.submit(fixture.id(),fixture.version(),"oracle-fixture");
                fixture=mappings.review(fixture.id(),fixture.version(),"oracle-fixture",true,"로컬 Oracle Free 실습 전용 승인");
            }
            ids.add(fixture.id());
        }
        return Map.of("sourceId",sourceId,"targetId",targetId,"mappingIds",ids);
    }
    private boolean oraclePlan(Map<String,Object> plan) {
        return oracle.matches(endpoint(((Number)plan.get("source_id")).longValue()),
            endpoint(((Number)plan.get("target_id")).longValue()),snapshots(plan));
    }
    public synchronized Map<String,Object> check(long id) {
        var plan=getPlan(id);
        if(List.of("RUNNING","COMPLETED").contains(plan.get("status"))) throw conflict("수행 중이거나 완료된 계획입니다.");
        String status="BLOCKED", message;
        if(oraclePlan(plan)) {
            try {
                var data=oracle.snapshot();
                if(!data.source().isEmpty() && data.target().isEmpty()) {
                    status="READY"; message="Oracle 원본 "+data.source().size()+"건 · 대상 0건 · 5개 컬럼 매핑 확인 · 수행 준비 완료";
                } else message="Oracle 원본이 비었거나 대상에 데이터가 있습니다. 실습 대상 초기화 후 다시 점검하세요.";
            } catch(PersistenceException e) { message="Oracle 실습 DB 접속 또는 테이블 점검 실패 · 설치와 환경 변수를 확인하세요."; }
        }
        else if(!demoPlan(plan)) message="연결 설정 저장됨 · 실제 JDBC/ODBC 드라이버 연결 및 DB 검증은 아직 수행하지 않았습니다.";
        else {
            try(var source=demoConnection(plan,true);var target=demoConnection(plan,false)) {
                int count=values(source,true).size(), existing=values(target,false).size();
                if(count>0 && existing==0) { status="READY"; message="모의 원본 "+count+"건 · 대상 0건 · 승인 매핑 스냅샷 확인 · 수행 준비 완료"; }
                else message="모의 원본에 데이터가 없거나 대상이 비어 있지 않습니다. 새 모의 DB로 계획을 만드세요.";
            } catch(PersistenceException e) { message="모의 DB 구조를 확인하지 못했습니다. 모의 DB를 다시 준비하세요."; }
        }
        mapper.checkPlan(id,status,now(),message);
        return getPlan(id);
    }
    public synchronized Map<String,Object> execute(long id) {
        var plan=getPlan(id);
        if(oraclePlan(plan)) return executeOracle(plan);
        if(!demoPlan(plan)) throw bad("수행은 앱에서 준비한 SQLite 또는 Oracle Free 실습 계획만 지원합니다.");
        if(!"READY".equals(plan.get("status"))) throw conflict("먼저 사전 점검을 통과해야 합니다.");
        if(mapper.startPlan(id)!=1) throw conflict("이미 수행 중입니다.");
        long runId=mapper.insertRun(id,now());
        try(var source=demoConnection(plan,true);var target=demoConnection(plan,false,ExecutorType.BATCH)) {
            var rows=values(source,true);
            if(rows.isEmpty() || !values(target,false).isEmpty()) throw new PersistenceException("실행 전 원본/대상 상태가 바뀌었습니다.");
            try {
                var targetMapper=target.getMapper(DemoDataMapper.class);
                int n=0, batch=((Number)plan.get("batch_size")).intValue();
                for(String value:rows) { targetMapper.insertTarget(value); if(++n%batch==0) target.flushStatements(); }
                target.commit();
            } catch(PersistenceException e) { target.rollback(); throw e; }
            mapper.finishRun(runId,"COMPLETED",now(),rows.size(),"SQLite 모의 이관 완료 · 사후 검증 대기");
            mapper.finishPlan(id,"COMPLETED");
        } catch(PersistenceException e) {
            mapper.finishRun(runId,"FAILED",now(),0,"모의 이관 실패 · 사전 점검 및 DB 상태를 확인하세요.");
            mapper.finishPlan(id,"FAILED");
        }
        return run(runId);
    }
    private Map<String,Object> executeOracle(Map<String,Object> plan) {
        long id=((Number)plan.get("id")).longValue();
        if(!"READY".equals(plan.get("status"))) throw conflict("먼저 사전 점검을 통과해야 합니다.");
        if(mapper.startPlan(id)!=1) throw conflict("이미 수행 중입니다.");
        long runId=mapper.insertRun(id,now());
        try {
            int copied=oracle.copy(((Number)plan.get("batch_size")).intValue());
            mapper.finishRun(runId,"COMPLETED",now(),copied,"Oracle Free 이관 완료 · 사후 검증 대기");
            mapper.finishPlan(id,"COMPLETED");
        } catch(RuntimeException e) {
            mapper.finishRun(runId,"FAILED",now(),0,"Oracle 이관 실패 · 대상 트랜잭션 종료 · 접속·테이블·대상 데이터 상태를 확인하세요.");
            mapper.finishPlan(id,"FAILED");
        }
        return run(runId);
    }
    public synchronized Map<String,Object> validate(long id) {
        var plan=getPlan(id);
        if((!demoPlan(plan) && !oraclePlan(plan)) || !"COMPLETED".equals(plan.get("status"))) throw conflict("모의 이관 완료 후 사후 검증할 수 있습니다.");
        var latest=mapper.latestCompletedRun(id);
        if(latest==null) throw conflict("완료된 수행 이력이 없습니다.");
        long runId=((Number)latest.get("id")).longValue();
        if(oraclePlan(plan)) {
            try {
                var c=oracle.compare(id);
                int mismatch=c.sourceOnlyCount()+c.targetOnlyCount()+c.differentCount();
                String status=mismatch==0 && c.sourceCount()==c.targetCount() && c.sourceChecksum().equals(c.targetChecksum()) ? "VERIFIED" : "MISMATCH";
                mapper.validateRun(runId,status,c.sourceCount(),c.targetCount(),mismatch,
                    "Oracle 건수·5개 컬럼 값·SHA-256 체크섬 "+(status.equals("VERIFIED")?"일치":"불일치")
                    +" · 원본 "+c.sourceChecksum()+" · 대상 "+c.targetChecksum());
                return run(runId);
            } catch(PersistenceException e) { throw conflict("Oracle 데이터를 읽지 못해 검증하지 못했습니다."); }
        }
        try(var source=demoConnection(plan,true);var target=demoConnection(plan,false)) {
            var a=values(source,true); var b=values(target,false);
            var different=new HashSet<>(a); different.removeAll(b);
            var extra=new HashSet<>(b); extra.removeAll(a);
            int mismatch=different.size()+extra.size();
            String status=a.equals(b)?"VERIFIED":"MISMATCH";
            mapper.validateRun(runId,status,a.size(),b.size(),mismatch,status.equals("VERIFIED")?"건수·계좌번호 값 일치 · 앞자리 0 보존 확인":"원본과 대상 데이터가 다릅니다.");
            return run(runId);
        } catch(PersistenceException e) { throw conflict("모의 DB를 읽지 못해 검증하지 못했습니다."); }
    }
    public synchronized Comparison comparison(long id) {
        var plan=getPlan(id);
        if(oraclePlan(plan)) {
            try { return oracle.compare(id); }
            catch(PersistenceException e) { throw conflict("Oracle 실습 데이터를 읽지 못했습니다."); }
        }
        if(!demoPlan(plan)) throw bad("데이터 비교는 SQLite 또는 Oracle Free 실습 계획에서 지원합니다.");
        try(var source=demoConnection(plan,true);var target=demoConnection(plan,false)) {
            target.getMapper(DemoDataMapper.class).queryOnly();
            var a=new TreeSet<>(values(source,true)); var b=new TreeSet<>(values(target,false));
            var keys=new TreeSet<>(a); keys.addAll(b);
            var rows=new ArrayList<ComparisonRow>();
            int matched=0, sourceOnly=0, targetOnly=0;
            for(String key:keys) {
                boolean inSource=a.contains(key), inTarget=b.contains(key);
                String status;
                if(inSource && inTarget) { status="MATCH"; matched++; }
                else if(inSource) { status="SOURCE_ONLY"; sourceOnly++; }
                else { status="TARGET_ONLY"; targetOnly++; }
                rows.add(new ComparisonRow(key,inSource?key:null,inTarget?key:null,status));
            }
            return new Comparison(id,now(),a.size(),b.size(),matched,sourceOnly,targetOnly,rows);
        } catch(PersistenceException e) { throw conflict("모의 DB를 읽지 못해 데이터를 비교하지 못했습니다."); }
    }
    private Map<String,Object> getPlan(long id) {
        var plan=mapper.plan(id);
        if(plan==null) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"계획이 없습니다.");
        plan.put("mappings",snapshots(plan)); return plan;
    }
    private Map<String,Object> endpoint(long id) {
        var connection=mapper.connection(id);
        if(connection==null) throw bad("등록된 연결을 선택하세요."); return connection;
    }
    private Map<String,Object> run(long id) { return mapper.run(id); }
    private List<Mapping> snapshots(Map<String,Object> plan) {
        try { return Arrays.asList(json.readValue((String)plan.get("mappings_json"),Mapping[].class)); }
        catch(Exception e) { throw new IllegalStateException("계획의 매핑 스냅샷을 읽지 못했습니다.",e); }
    }
    private boolean demoPlan(Map<String,Object> plan) {
        var source=endpoint(((Number)plan.get("source_id")).longValue());
        var target=endpoint(((Number)plan.get("target_id")).longValue());
        var snapshots=snapshots(plan);
        return "SQLITE".equals(source.get("db_type")) && "SQLITE".equals(target.get("db_type")) && !source.get("demo_group").equals("") && source.get("demo_group").equals(target.get("demo_group"))
            && source.get("demo_role").equals("source") && target.get("demo_role").equals("target")
            && snapshots.size()==1 && fixture(snapshots.get(0));
    }
    private static boolean fixture(Mapping m) {
        return m.sourceTable().equals("DEMO_ACCOUNT_SOURCE") && m.sourceColumn().equals("ACCT_NO")
            && m.targetTable().equals("DEMO_ACCOUNT_TARGET") && m.targetColumn().equals("ACCT_NO")
            && m.owner().equals("demo-fixture") && m.transformRule().equals("문자열 그대로 복사 · 앞자리 0 보존");
    }
    private SqlSession demoConnection(Map<String,Object> plan,boolean source) {
        return demoConnection(plan,source,ExecutorType.SIMPLE);
    }
    private SqlSession demoConnection(Map<String,Object> plan,boolean source,ExecutorType executor) {
        var endpoint=endpoint(((Number)plan.get(source?"source_id":"target_id")).longValue());
        var session=open((String)endpoint.get("demo_group"),source?"source":"target",executor);
        try {
            if(source) session.getMapper(DemoDataMapper.class).queryOnly();
            return session;
        } catch(RuntimeException e) { session.close(); throw e; }
    }
    private SqlSession open(String group,String role,ExecutorType executor) { return demoSessions.open(url(group,role),executor); }
    private String url(String group,String role) {
        if(!group.matches("[a-f0-9-]{36}") || !List.of("source","target").contains(role)) throw bad("모의 DB 경로가 올바르지 않습니다.");
        return "jdbc:sqlite:"+directory.resolve(group+"-"+role+".sqlite");
    }
    private static List<String> values(SqlSession session,boolean source) {
        var mapper=session.getMapper(DemoDataMapper.class);
        return source ? mapper.sourceValues() : mapper.targetValues();
    }
    private static String clean(String value) { return value==null?"":value.strip(); }
    private static String now() { return Instant.now().toString(); }
    static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT,message); }
}
