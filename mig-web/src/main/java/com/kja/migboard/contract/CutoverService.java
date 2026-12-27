package com.kja.migboard.contract;

import com.kja.migcommon.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import java.time.Instant;
import java.nio.file.Path;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class CutoverService {
    public record Ref(String id,int version){}
    private final ContractMapper dao;
    private final ObjectMapper json;
    private final String privateKey;
    public CutoverService(ContractMapper dao,ObjectMapper json,@Value("${mig.approval-private-key:}") String privateKey){
        this.dao=dao;this.json=json;this.privateKey=privateKey;
    }
    public List<ContractRevision> approved(){return dao.approved();}
    public List<CutoverPlanRow> list(){return dao.cutovers();}
    @Transactional public CutoverPlanRow create(String name,String members,String actor)throws Exception{
        if(members==null||members.length()>10_000)throw new IllegalArgumentException("이관 세트 입력 제한");
        List<Ref> refs=new ArrayList<>();
        for(String line:members.split("\\R")){
            if(line.isBlank())continue;
            String[] parts=line.strip().split(":");
            if(parts.length!=2)throw new IllegalArgumentException("문서ID:개정번호 형식");
            refs.add(new Ref(UUID.fromString(parts[0]).toString(),Integer.parseInt(parts[1])));
        }
        if(refs.isEmpty()||refs.size()>50)throw new IllegalArgumentException("문서 1~50건 선택");
        var row=new CutoverPlanRow(UUID.randomUUID().toString(),name,actor,Instant.now().toString(),json.writeValueAsString(refs));
        CutoverPlan p=plan(row);p.validate();
        // Bound stored/exportable payload before saving; no implicit key generation.
        if(json.writeValueAsBytes(p).length>=CutoverPlan.MAX_BYTES*3/4)throw new IllegalArgumentException("이관 세트 파일 크기 제한");
        dao.insertCutover(row);return row;
    }
    public CutoverPlan plan(String id)throws Exception{
        var r=dao.cutover(id);if(r==null)throw new ResponseStatusException(NOT_FOUND,"이관 세트를 찾을 수 없습니다.");
        return plan(r);
    }
    private CutoverPlan plan(CutoverPlanRow r)throws Exception{
        List<Ref> refs=json.readValue(r.refsJson(),new TypeReference<List<Ref>>(){});
        List<ApprovalBundle.Approved> docs=new ArrayList<>();
        for(Ref ref:refs){
            var a=dao.revision(ref.id(),ref.version());
            if(a==null||!a.status().equals("APPROVED"))throw new IllegalArgumentException("승인된 정확한 개정본만 선택할 수 있습니다.");
            docs.add(new ApprovalBundle.Approved(a.documentId(),a.version(),a.actor(),a.changedAt(),a.sha256(),a.markdown()));
        }
        return new CutoverPlan(r.id(),r.name(),r.createdBy(),r.createdAt(),docs);
    }
    public byte[] export(String id)throws Exception{
        if(privateKey.isBlank())throw new ResponseStatusException(SERVICE_UNAVAILABLE,"웹 승인 서명 키 설정 필요");
        return plan(id).sign(ApprovalBundle.privateKey(Path.of(privateKey)));
    }
}
