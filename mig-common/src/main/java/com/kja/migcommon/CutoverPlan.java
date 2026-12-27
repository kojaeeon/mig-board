package com.kja.migcommon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import java.security.*;
import java.time.Instant;
import java.util.*;
import static com.kja.migcommon.MappingSpec.require;

/** Ordered, immutable set of approved table contracts. One signature covers the entire handoff. */
public record CutoverPlan(String id,String name,String createdBy,String createdAt,List<ApprovalBundle.Approved> documents) {
    public static final int MAX_BYTES=20_000_000;
    private static final ObjectMapper JSON=new ObjectMapper().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private record Envelope(String format,String payload,String signature){}
    public void validate(){
        UUID.fromString(id);Instant.parse(createdAt);
        require(name!=null&&!name.isBlank()&&name.length()<=120&&createdBy!=null&&!createdBy.isBlank(),"이관 세트 정보 오류");
        require(documents!=null&&!documents.isEmpty()&&documents.size()<=50,"세트 문서 1~50건");
        Set<String> seen=new HashSet<>(),targets=new HashSet<>();
        for(var a:documents){
            ApprovalBundle.validate(a);
            var spec=MappingSpec.parse(a.markdown());var target=spec.target();
            require(seen.add(a.documentId()),"동일 문서의 중복 개정 선택 금지");
            require(targets.add(target.profile()+":"+target.qualified()),"중복 대상 테이블 금지");
        }
    }
    public byte[] sign(PrivateKey key)throws Exception{
        validate();byte[] payload=JSON.writeValueAsBytes(this);
        require(payload.length<MAX_BYTES*3/4,"세트 파일 크기 제한");
        Signature s=Signature.getInstance("Ed25519");s.initSign(key);s.update(payload);
        byte[] out=JSON.writeValueAsBytes(new Envelope("MIGBOARD-CUTOVER-1",Base64.getEncoder().encodeToString(payload),Base64.getEncoder().encodeToString(s.sign())));
        require(out.length<MAX_BYTES,"세트 파일 크기 제한");return out;
    }
    public static CutoverPlan verify(byte[] envelope,PublicKey key)throws Exception{
        require(envelope.length<MAX_BYTES,"세트 파일 크기 제한");
        var e=JSON.readValue(envelope,Envelope.class);
        require("MIGBOARD-CUTOVER-1".equals(e.format()),"이관 세트 형식 오류");
        byte[] payload=Base64.getDecoder().decode(e.payload());
        Signature sig=Signature.getInstance("Ed25519");sig.initVerify(key);sig.update(payload);
        require(sig.verify(Base64.getDecoder().decode(e.signature())),"이관 세트 서명 오류");
        CutoverPlan plan=JSON.readValue(payload,CutoverPlan.class);plan.validate();return plan;
    }
}
