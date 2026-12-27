package com.kja.migbatch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kja.migcommon.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static com.kja.migcommon.MappingSpec.require;

/** Sequential cutover orchestration; never claims an atomic multi-database transaction. */
final class CutoverRunner {
    private static final ObjectMapper JSON=new ObjectMapper();
    record State(String planId,String bundleSha256,boolean lab,String status,String changedAt,List<BatchMain.Baseline> baselines){}
    static int execute(String[] args,Map<String,String> env)throws Exception{
        boolean run=args[0].equals("run-set"),verify=args[0].equals("verify-set");
        Set<String> flags=new HashSet<>(Arrays.asList(args).subList(4,args.length));
        require(flags.size()==args.length-4&&Set.of("--lab","--confirm-frozen","--resume").containsAll(flags),"세트 옵션 형식 오류");
        require(run==flags.contains("--confirm-frozen"),"run-set만 --confirm-frozen 필요");
        boolean resume=flags.contains("--resume"),lab=flags.contains("--lab");
        require(run||!resume,"--resume은 run-set에만 사용");
        Path input=Path.of(args[1]);require(Files.size(input)<CutoverPlan.MAX_BYTES,"세트 파일 크기 제한");
        byte[] bytes=Files.readAllBytes(input);String hash=ApprovalBundle.sha256(bytes);
        CutoverPlan plan=CutoverPlan.verify(bytes,ApprovalBundle.publicKey(Path.of(args[2])));
        Path root=Path.of(args[3]).toAbsolutePath().normalize();Files.createDirectories(root);
        Path stateFile=root.resolve("cutover.state.json");
        try(FileChannel channel=FileChannel.open(root.resolve("cutover.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);var lock=channel.tryLock()){
            require(lock!=null,"동일 이관 세트 작업 폴더 실행 중");
            State old=Files.exists(stateFile)?JSON.readValue(Files.readAllBytes(stateFile),State.class):null;
            require(!resume||old!=null,"이관 세트 재시작 상태 없음");
            require(old==null||old.planId().equals(plan.id())&&old.bundleSha256().equals(hash)&&old.lab()==lab,"이관 세트 또는 모드 변경 감지");
            require(!run||old==null||resume&&!"COMPLETED".equals(old.status()),"이미 실행된 이관 세트");
            require(old==null||old.baselines()!=null&&old.baselines().size()==plan.documents().size(),"세트 기준 상태 손상");
            List<BatchMain.Baseline> baselines=new ArrayList<>();
            List<Path> folders=new ArrayList<>();
            Set<String> actualTargets=new HashSet<>();
            List<String> status=new ArrayList<>();
            for(int i=0;i<plan.documents().size();i++){
                var a=plan.documents().get(i);
                var table=MappingSpec.parse(a.markdown()).target();
                String url=env.get("MIG_"+table.profile()+"_URL");
                require(url!=null&&actualTargets.add(url+"|"+table.qualified()),"중복 실제 대상 또는 연결 환경 설정 누락");
                Path dir=root.resolve(String.format("%03d-%s",i+1,a.documentId()));
                Path ledger=dir.resolve(BatchMain.planKey(a)+".state.json");
                BatchMain.Ledger row=Files.exists(ledger)?JSON.readValue(Files.readAllBytes(ledger),BatchMain.Ledger.class):null;
                require(row==null||old!=null,"세트 작업 폴더에 기존 테이블 상태 존재");
                folders.add(dir);status.add(row==null?"NEW":row.status());
            }
            // Preflight ALL members before any new target writes.
            for(int i=0;i<plan.documents().size();i++){
                var a=plan.documents().get(i);String state=status.get(i);
                System.out.println("세트 사전/최종 검증 "+(i+1)+"/"+plan.documents().size());
                boolean memberVerify=verify||state.equals("COMPLETED");
                baselines.add(BatchMain.executeApproved(a,folders.get(i),env,false,memberVerify,!memberVerify&&!state.equals("NEW"),lab,old==null?null:old.baselines().get(i)));
            }
            if(!run){
                System.out.println(verify?"세트 전체 대사 완료":"세트 사전 검사 완료. 적재하지 않았습니다.");return 0;
            }
            write(stateFile,plan,hash,lab,"RUNNING",baselines);
            for(int i=0;i<plan.documents().size();i++){
                if(status.get(i).equals("COMPLETED"))continue;
                System.out.println("세트 테이블 실행 "+(i+1)+"/"+plan.documents().size());
                BatchMain.executeApproved(plan.documents().get(i),folders.get(i),env,true,false,!status.get(i).equals("NEW"),lab,baselines.get(i));
            }
            // Revalidate completed data in the exact approved order again before marking the set complete.
            for(int i=0;i<plan.documents().size();i++)BatchMain.executeApproved(plan.documents().get(i),folders.get(i),env,false,true,false,lab,baselines.get(i));
            write(stateFile,plan,hash,lab,"COMPLETED",baselines);
            System.out.println("서명 이관 세트 전체 완료: "+plan.documents().size()+" 테이블");return 0;
        }
    }
    private static void write(Path path,CutoverPlan plan,String hash,boolean lab,String status,List<BatchMain.Baseline> baselines)throws Exception{
        BatchMain.atomic(path,JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(new State(plan.id(),hash,lab,status,Instant.now().toString(),List.copyOf(baselines))));
    }
}
