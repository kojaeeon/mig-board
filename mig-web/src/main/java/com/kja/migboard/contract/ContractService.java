package com.kja.migboard.contract;

import com.kja.migcommon.*;
import com.kja.migboard.catalog.CatalogService;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class ContractService {
    private final ContractMapper dao;
    private final CatalogService catalog;
    private final String privateKeyPath;
    private final String evidencePublicKey;
    public ContractService(ContractMapper dao,CatalogService catalog,@Value("${mig.approval-private-key:}") String privateKeyPath,@Value("${mig.evidence-public-key:}") String evidencePublicKey){
        this.dao=dao;this.catalog=catalog;this.privateKeyPath=privateKeyPath;this.evidencePublicKey=evidencePublicKey;
    }
    public List<ContractRevision> list(String owner,boolean admin){return dao.list(admin?null:owner);}
    public ContractRevision current(String id,String owner,boolean admin){
        ContractRevision r=dao.current(id);
        if(r==null||(!admin&&!r.owner().equals(owner)))throw new ResponseStatusException(NOT_FOUND,"문서를 찾을 수 없습니다.");
        return r;
    }
    public ContractRevision revision(String id,int version,String owner,boolean admin){
        current(id,owner,admin);
        var r=dao.revision(id,version);
        if(r==null)throw new ResponseStatusException(NOT_FOUND,"개정본을 찾을 수 없습니다.");
        return r;
    }
    public List<ContractRevision> history(String id,String owner,boolean admin){current(id,owner,admin);return dao.history(id);}
    @Transactional public ContractRevision create(String md,String owner,String actor){
        var spec=MappingSpec.parse(md);
        var pin=catalog.validate(spec);TargetDdl.render(spec);
        String id=UUID.randomUUID().toString();
        var r=make(id,1,md,spec,"DRAFT",owner,actor,"초안 생성");
        dao.create(id,owner);dao.append(r);catalog.recordPin(id,1,pin);return r;
    }
    @Transactional public ContractRevision transition(String id,int version,String action,String md,String note,String owner,String actor,boolean admin){
        var old=current(id,owner,admin);
        if(old.version()!=version)throw new ResponseStatusException(CONFLICT,"다른 사용자가 문서를 변경했습니다. 새로고침하세요.");
        boolean own=old.owner().equals(owner);
        String state;String content=old.markdown();String memo=note==null?"":note.strip();
        if(memo.length()>1000)throw new IllegalArgumentException("검토 의견 1000자 제한");
        switch(action){
            case "edit" -> {
                must(own&&Set.of("DRAFT","RETURNED").contains(old.status()));
                state="DRAFT";content=md;
            }
            case "submit" -> {
                must(own&&Set.of("DRAFT","RETURNED").contains(old.status()));
                state="SUBMITTED";
            }
            case "return" -> {
                must(admin&&!own&&old.status().equals("SUBMITTED"));
                if(memo.isBlank())throw new IllegalArgumentException("반려 사유를 입력하세요.");
                state="RETURNED";
            }
            case "approve" -> {
                must(admin&&!own&&old.status().equals("SUBMITTED"));
                MappingSpec.parse(content).requireReady();
                state="APPROVED";
            }
            case "successor" -> {
                must(own&&old.status().equals("APPROVED"));
                state="DRAFT";
            }
            default -> throw new IllegalArgumentException("지원하지 않는 작업");
        }
        var spec=MappingSpec.parse(content);
        if("submit".equals(action))spec.requireReady();
        CatalogService.Pin pin=catalog.pin(id,old.version());
        if(Set.of("edit","submit","approve").contains(action)){
            var latest=catalog.validate(spec);TargetDdl.render(spec);
            if("approve".equals(action)&&!latest.equals(pin))throw new IllegalArgumentException("AS-IS 기준 메타가 제출 후 변경되었거나 이전 제출본입니다. 반려 후 다시 검증·제출하세요.");
            pin=latest;
        }
        if(dao.advance(id,version)!=1)throw new ResponseStatusException(CONFLICT,"개정 충돌");
        var next=make(id,version+1,content,spec,state,old.owner(),actor,memo);
        dao.append(next);catalog.recordPin(id,next.version(),pin);return next;
    }
    @Transactional public ContractRevision editRule(String id,int version,RuleEditor.Edit edit,String owner,String actor,boolean admin){
        var doc=current(id,owner,admin);
        if(doc.version()!=version)throw new ResponseStatusException(CONFLICT,"개정 충돌");
        must(doc.owner().equals(owner)&&Set.of("DRAFT","RETURNED").contains(doc.status()));
        return transition(id,version,"edit",RuleEditor.edit(doc.markdown(),edit),"규칙 그리드 편집",owner,actor,admin);
    }
    @Transactional public ContractRevision editMapping(String id,int version,String mapping,String owner,String actor,boolean admin){
        var doc=current(id,owner,admin);
        if(doc.version()!=version)throw new ResponseStatusException(CONFLICT,"개정 충돌");
        must(doc.owner().equals(owner)&&Set.of("DRAFT","RETURNED").contains(doc.status()));
        return transition(id,version,"edit",RuleEditor.replaceMapping(doc.markdown(),mapping),"고급 매핑 편집",owner,actor,admin);
    }
    public CatalogService.Pin catalogPin(String id,int version,String owner,boolean admin){revision(id,version,owner,admin);return catalog.pin(id,version);}
    public boolean catalogPinnedToLatest(MappingSpec spec,CatalogService.Pin pin){
        if(pin==null)return false;
        var current=catalog.latest(spec.source().profile(),spec.source().schema());return current!=null&&current.id()==pin.snapshotId();
    }
    public String exportTargetDdl(String id,int version,String owner,boolean admin){
        var r=revision(id,version,owner,admin);must(r.status().equals("APPROVED"));
        try{
            var pin=catalog.pin(id,version);
            String prefix=pin==null?"-- AS-IS 메타: 이전 승인본 (SQLite 카탈로그 검증 이력 없음)\n":"-- AS-IS 메타 스냅샷 #"+pin.snapshotId()+" / 테이블 SHA-256 "+pin.tableSha256()+"\n";
            return prefix+TargetDdl.approved(new ApprovalBundle.Approved(id,version,r.actor(),r.changedAt(),r.sha256(),r.markdown()));
        }
        catch(IllegalArgumentException e){throw new ResponseStatusException(BAD_REQUEST,"승인된 정의에 미지원 DDL 규칙이 있습니다. 새 개정에서 검토하세요.");}
    }
    public String exportApprovedMd(String id,int version,String owner,boolean admin){
        var r=revision(id,version,owner,admin);
        must(r.status().equals("APPROVED"));
        var pin=catalog.pin(id,version);
        return ApprovedDocument.render(new ApprovalBundle.Approved(id,version,r.actor(),r.changedAt(),r.sha256(),r.markdown()),pin==null?null:pin.snapshotId(),pin==null?null:pin.tableSha256());
    }
    public byte[] export(String id,int version,String owner,boolean admin)throws Exception{
        must(admin);
        var r=revision(id,version,owner,true);
        must(r.status().equals("APPROVED"));
        if(privateKeyPath.isBlank())throw new ResponseStatusException(SERVICE_UNAVAILABLE,"서명 키 설정 필요: MIGBOARD_APPROVAL_PRIVATE_KEY");
        return ApprovalBundle.sign(new ApprovalBundle.Approved(id,version,r.actor(),r.changedAt(),r.sha256(),r.markdown()),ApprovalBundle.privateKey(Path.of(privateKeyPath)));
    }
    public List<EvidenceRow> evidence(String id,int version,String owner,boolean admin){
        must(admin);revision(id,version,owner,true);return dao.evidence(id,version);
    }
    @Transactional public void importEvidence(byte[] bytes,String id,int version,String actor,boolean admin)throws Exception{
        must(admin);
        if(evidencePublicKey.isBlank())throw new ResponseStatusException(SERVICE_UNAVAILABLE,"증적 검증 공개키 설정 필요");
        ExecutionEvidence e=ExecutionEvidence.verify(bytes,ApprovalBundle.publicKey(Path.of(evidencePublicKey)));
        must(e.documentId().equals(id)&&e.version()==version);
        var r=dao.revision(e.documentId(),e.version());
        must(r!=null&&r.status().equals("APPROVED")&&r.sha256().equals(e.mdSha256()));
        if(dao.insertEvidence(new EvidenceRow(e.attempt(),e.documentId(),e.version(),e.mdSha256(),e.status(),e.lab(),e.sourceRows(),e.targetRows(),e.identicalRows(),e.expectedSha256(),e.startedAt(),e.finishedAt(),actor,Instant.now().toString()))!=1)
            throw new ResponseStatusException(CONFLICT,"이미 등록한 실행 증적입니다.");
    }
    private static ContractRevision make(String id,int version,String md,MappingSpec spec,String state,String owner,String actor,String note){
        return new ContractRevision(id,version,spec.title(),spec.track(),spec.target().qualified(),md,ApprovalBundle.mdHash(md),state,actor,Instant.now().toString(),note,owner);
    }
    private static void must(boolean ok){if(!ok)throw new ResponseStatusException(FORBIDDEN,"현재 상태 또는 계정으로 작업할 수 없습니다.");}
}
