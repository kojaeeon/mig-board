package com.kja.migbatch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kja.migcommon.*;
import com.kja.migcommon.catalog.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.springframework.batch.core.BatchStatus;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static com.kja.migcommon.MappingSpec.require;

/** Independent CLI. No web app, no business credentials in the approval bundle, no implicit database writes. */
public final class BatchMain {
    private static final ObjectMapper JSON=new ObjectMapper();
    record Baseline(long sourceRows,String expectedSha256,String sourceFingerprint,String targetFingerprint){}
    record Ledger(String documentId,int version,String mdSha256,String sourceFingerprint,String targetFingerprint,
                  String expectedSha256,long sourceRows,String status){}
    public static void main(String[] args){
        try {int status=execute(args,System.getenv());if(status!=0)System.exit(status);}
        catch(Exception e){
            System.err.println("실행 중단: "+safeMessage(e));System.exit(2);
        }
    }
    static String safeMessage(Exception e){
        // Never log driver URLs, exceptions containing values, credentials or rows.
        if(e instanceof IllegalArgumentException && e.getMessage()!=null && e.getMessage().length()<300
            && !e.getMessage().contains("jdbc:") && !e.getMessage().contains("password"))return e.getMessage();
        return "요청/서명/DB/파일 검사 실패 ("+e.getClass().getSimpleName()+")";
    }
    static int execute(String[] args,Map<String,String> env)throws Exception{
        if(args.length==2&&args[0].equals("keygen")){
            ApprovalBundle.generateKeys(Path.of(args[1]));
            System.out.println("서명 키 생성 완료. private은 웹 서버만, public은 배치 호스트만 보관하세요.");return 0;
        }
        if(args.length==3&&args[0].equals("lab-init")){
            LabFixtures.create(Path.of(args[1]),args[2]);return 0;
        }
        if(args.length==3&&args[0].equals("probe")){
            require(args[2].matches("[A-Z][A-Z0-9_]{0,63}"),"프로필 이름 형식 오류");
            var engine=MappingSpec.Engine.valueOf(args[1]);
            var table=new MappingSpec.Table(args[2],engine,null,"DUMMY","DUMMY",List.of(),List.of(),List.of(),List.of());
            var profile=DbProfile.from(table,env,false);
            try(var c=profile.dataSource().getConnection()){
                c.setReadOnly(true);
                System.out.println("DB: "+c.getMetaData().getDatabaseProductName());
                System.out.println("version: "+JSON.writeValueAsString(c.getMetaData().getDatabaseProductVersion()));
                System.out.println("Driver: "+c.getMetaData().getDriverVersion());
            }return 0;
        }
        if(args.length==5&&args[0].equals("catalog-export")){
            var engine=MappingSpec.Engine.valueOf(args[1]);String profile=args[2],schema=MappingSpec.ident(args[3]);
            require(profile.matches("[A-Z][A-Z0-9_]{0,63}"),"프로필 이름 형식 오류");
            Path output=Path.of(args[4]);require(!Files.exists(output),"이미 있는 메타 파일은 덮어쓰지 않습니다");
            var table=new MappingSpec.Table(profile,engine,null,schema,"DUMMY",List.of(),List.of(),List.of(),List.of());
            var db=DbProfile.from(table,env,false);
            byte[] bytes;
            try(var c=db.dataSource().getConnection()){bytes=CatalogReader.capture(c,profile,engine,schema).bytes();}
            require(bytes.length<=CatalogSnapshot.MAX_BYTES,"메타 파일 크기 제한");
            writeNew(output,bytes);System.out.println("메타 JSON 추출 완료. 업무 데이터는 조회하지 않았습니다.");return 0;
        }
        if(args.length==4&&args[0].equals("ddl")){
            Path input=Path.of(args[1]),output=Path.of(args[3]);require(Files.size(input)<2_000_000,"승인 번들 크기 제한");
            require(!Files.exists(output),"이미 있는 DDL 파일은 덮어쓰지 않습니다");
            var approved=ApprovalBundle.verify(Files.readAllBytes(input),ApprovalBundle.publicKey(Path.of(args[2])));
            writeNew(output,TargetDdl.approved(approved).getBytes(StandardCharsets.UTF_8));System.out.println("승인 TO-BE 검토용 DDL 생성 완료. DB에 연결하지 않았습니다.");return 0;
        }
        if(args.length==0||args[0].equals("--help")){
            System.out.println("keygen <key-dir>\nlab-init <new-dir> <oracle-tibero|tibero-tibero|column-transform>\nprobe <ORACLE|TIBERO> <profile>\ncatalog-export <ORACLE|TIBERO> <profile> <schema> <new.json>\nddl <approved.json> <public.key> <new.sql>\ncheck <approved.json> <public.key> <work-dir> [--lab]\nverify <approved.json> <public.key> <work-dir> [--lab]\nrun <approved.json> <public.key> <work-dir> --confirm-frozen [--resume] [--lab]\ncheck-set|verify-set <cutover.json> <public.key> <work-dir> [--lab]\nrun-set <cutover.json> <public.key> <work-dir> --confirm-frozen [--resume] [--lab]");
            return 0;
        }
        if(args.length>=4&&Set.of("check-set","run-set","verify-set").contains(args[0])){
            return CutoverRunner.execute(args,env);
        }
        require(args.length>=4&&Set.of("check","run","verify").contains(args[0]),"명령 형식: --help");
        boolean run=args[0].equals("run"), verify=args[0].equals("verify");Set<String> flags=new HashSet<>(Arrays.asList(args).subList(4,args.length));
        require(flags.size()==args.length-4&&Set.of("--lab","--confirm-frozen","--resume").containsAll(flags),"지원하지 않는 옵션");
        require(!run||flags.contains("--confirm-frozen"),"실제 실행은 원본 동결 및 대상 독점 사용 확인 필요 (--confirm-frozen)");
        require(run||!flags.contains("--confirm-frozen"),"check/verify 옵션 확인");
        require(!verify||!flags.contains("--resume"),"verify는 재시작 옵션 미사용");
        boolean lab=flags.contains("--lab"),resume=flags.contains("--resume");
        Path bundle=Path.of(args[1]);require(Files.size(bundle)<2_000_000,"승인 번들 크기 제한");
        var approved=ApprovalBundle.verify(Files.readAllBytes(bundle),ApprovalBundle.publicKey(Path.of(args[2])));
        executeApproved(approved,Path.of(args[3]),env,run,verify,resume,lab,null);return 0;
    }
    static String planKey(ApprovalBundle.Approved approved){
        return ApprovalBundle.sha256((approved.documentId()+":"+approved.version()+":"+approved.mdSha256()).getBytes(StandardCharsets.UTF_8));
    }
    static Baseline executeApproved(ApprovalBundle.Approved approved,Path work,Map<String,String> env,boolean run,boolean verify,boolean resume,boolean lab,Baseline expected)throws Exception{
        MappingSpec spec=MappingSpec.parse(approved.markdown());spec.requireReady();
        DbProfile source=DbProfile.from(spec.source(),env,lab),target=DbProfile.from(spec.target(),env,lab);
        require(!source.fingerprint().equals(target.fingerprint()),"동일 원본과 대상 금지");
        // Same-qualified-table and same URL under different users must not be accepted as a distinct target.
        String sourceUrl=env.get("MIG_"+spec.source().profile()+"_URL"),targetUrl=env.get("MIG_"+spec.target().profile()+"_URL");
        require(!sourceUrl.equals(targetUrl)||!spec.source().qualified().equals(spec.target().qualified()),"동일 DB 테이블 금지");
        String evidenceKey=env.get("MIG_BATCH_EVIDENCE_PRIVATE_KEY");
        if(evidenceKey!=null&&!evidenceKey.isBlank())ApprovalBundle.privateKey(Path.of(evidenceKey));
        int chunk=Integer.parseInt(env.getOrDefault("MIG_BATCH_CHUNK","500"));require(chunk>=1&&chunk<=5000,"청크 크기 1~5000");
        Path root=work.toAbsolutePath().normalize();Files.createDirectories(root);
        String plan=planKey(approved);
        Path ledgerFile=root.resolve(plan+".state.json");
        try(FileChannel channel=FileChannel.open(root.resolve("batch.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            var lock=channel.tryLock()){
            require(lock!=null,"이 작업 디렉터리에서 다른 실행 중");
            Ledger prior=Files.exists(ledgerFile)?JSON.readValue(Files.readAllBytes(ledgerFile),Ledger.class):null;
            require(!resume||prior!=null,"재시작 상태 없음");
            require(verify||resume||prior==null,"이미 실행된 개정본: 완료 여부 확인 후 필요한 경우 --resume");
            if(prior!=null){
                require(verify||!"COMPLETED".equals(prior.status()),"완료된 개정본은 재실행하지 않습니다");
                require(prior.documentId().equals(approved.documentId())&&prior.version()==approved.version()&&prior.mdSha256().equals(approved.mdSha256())
                    &&prior.sourceFingerprint().equals(source.fingerprint())&&prior.targetFingerprint().equals(target.fingerprint()),"원본/대상/개정본 변경 감지");
            }
            String attempt=UUID.randomUUID().toString(),started=Instant.now().toString();
            MigrationScan.Result before=null;
            try {
                before=MigrationScan.scan(spec,source,target,resume||verify);
                Baseline baseline=new Baseline(before.sourceRows(),before.expectedSha256(),source.fingerprint(),target.fingerprint());
                require(expected==null||expected.equals(baseline),"세트 동결 기준 또는 DB 프로필 변경 감지");
                if(prior!=null)require(prior.expectedSha256().equals(before.expectedSha256())&&prior.sourceRows()==before.sourceRows(),"동결 원본 데이터 변경 감지. 재개 중단");
                if(!run){
                    if(verify)require(before.sourceRows()==before.targetRows()&&before.sourceRows()==before.identicalRows(),"키별 전체 검증 실패");
                    report(root,env,new ExecutionEvidence(approved.documentId(),approved.version(),approved.mdSha256(),attempt,started,Instant.now().toString(),verify?"VERIFIED":"CHECKED",lab,before.sourceRows(),before.targetRows(),before.identicalRows(),before.expectedSha256(),verify?"ALL_ROWS_MATCH":"READ_ONLY_CHECK"));
                    System.out.println((verify?"전체 검증 완료: ":"사전검사 완료: ")+before.sourceRows()+"건, 대상 "+before.targetRows()+"건. 적재하지 않았습니다.");return baseline;
                }
                Ledger running=new Ledger(approved.documentId(),approved.version(),approved.mdSha256(),source.fingerprint(),target.fingerprint(),before.expectedSha256(),before.sourceRows(),"RUNNING");
                atomic(ledgerFile,JSON.writeValueAsBytes(running));
                // The job repository is local H2, not the source or target DB; replay is deliberately idempotent.
                DriverManagerDataSource jobDb=new DriverManagerDataSource("jdbc:h2:file:"+root.resolve("batch-meta").toString(),"sa","");
                jobDb.setDriverClassName("org.h2.Driver");
                var result=MigrationJob.run(spec,source,target,jobDb,chunk,attempt);
                require(result.getStatus()==BatchStatus.COMPLETED,"청크 처리 실패. 원인 확인 후 동일 승인본으로 재개");
                var after=MigrationScan.scan(spec,source,target,true);
                require(before.expectedSha256().equals(after.expectedSha256())&&before.sourceRows()==after.sourceRows(),"동결 원본 변경 감지");
                require(after.sourceRows()==after.targetRows()&&after.sourceRows()==after.identicalRows(),"최종 건수/키/값 검증 실패");
                report(root,env,new ExecutionEvidence(approved.documentId(),approved.version(),approved.mdSha256(),attempt,started,Instant.now().toString(),"COMPLETED",lab,after.sourceRows(),after.targetRows(),after.identicalRows(),after.expectedSha256(),"ALL_ROWS_MATCH"));
                atomic(ledgerFile,JSON.writeValueAsBytes(new Ledger(running.documentId(),running.version(),running.mdSha256(),running.sourceFingerprint(),running.targetFingerprint(),running.expectedSha256(),running.sourceRows(),"COMPLETED")));
                System.out.println("이관 및 키별 전체 검증 완료: "+after.sourceRows()+"건");return baseline;
            } catch(Exception e){
                // Leave a RUNNING ledger after interruption/failure; explicit resume verifies frozen-source hash and every existing target row.
                report(root,env,new ExecutionEvidence(approved.documentId(),approved.version(),approved.mdSha256(),attempt,started,Instant.now().toString(),"FAILED",lab,before==null?-1:before.sourceRows(),-1,-1,before==null?null:before.expectedSha256(),safeMessage(e)));
                throw e;
            }
        }
    }
    private static void report(Path root,Map<String,String> env,ExecutionEvidence report)throws Exception{
        Path p=root.resolve("report-"+report.attempt()+".json");
        report.validate();
        atomic(p,JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(report));
        String evidenceKey=env.get("MIG_BATCH_EVIDENCE_PRIVATE_KEY");
        if(evidenceKey!=null&&!evidenceKey.isBlank()){
            atomic(root.resolve("evidence-"+report.attempt()+".json"),report.sign(ApprovalBundle.privateKey(Path.of(evidenceKey))));
        }
    }
    static void writeNew(Path path,byte[] data)throws Exception{
        // CREATE_NEW prevents overwriting a previously reviewed file. No DB action.
        boolean created=false;
        try(var out=Files.newOutputStream(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
            created=true;out.write(data);
        }catch(Exception e){if(created)Files.deleteIfExists(path);throw e;}
    }
    static void atomic(Path path,byte[] data)throws Exception{
        Path tmp=Files.createTempFile(path.getParent(),".mig-",".tmp");
        try{
            try(FileChannel channel=FileChannel.open(tmp,StandardOpenOption.WRITE)){
                java.nio.ByteBuffer buffer=java.nio.ByteBuffer.wrap(data);while(buffer.hasRemaining())channel.write(buffer);channel.force(true);
            }
            Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
}
