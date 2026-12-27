package com.kja.migcommon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import java.security.*;
import java.time.Instant;
import java.util.*;
import static com.kja.migcommon.MappingSpec.require;

/** Signed batch summary. Separate signer from the web approval signer. No row-level values. */
public record ExecutionEvidence(String documentId,int version,String mdSha256,String attempt,String startedAt,String finishedAt,
                                String status,boolean lab,long sourceRows,long targetRows,long identicalRows,String expectedSha256,String message) {
    private static final ObjectMapper JSON=new ObjectMapper().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private record Envelope(String format,String payload,String signature){}
    public void validate(){
        UUID.fromString(documentId);UUID.fromString(attempt);
        require(version>0&&hash(mdSha256)&&!Instant.parse(finishedAt).isBefore(Instant.parse(startedAt)),"증적 개정/시간/해시 오류");
        require(Set.of("CHECKED","COMPLETED","VERIFIED","FAILED").contains(status),"증적 상태 오류");
        require(sourceRows>=-1&&targetRows>=-1&&identicalRows>=-1&&message!=null&&message.length()<=300,"증적 수치/메시지 오류");
        if(!"FAILED".equals(status)){
            require(sourceRows>=0&&targetRows>=0&&identicalRows>=0&&identicalRows<=sourceRows&&identicalRows<=targetRows&&hash(expectedSha256),"증적 건수/해시 불일치");
            if(Set.of("COMPLETED","VERIFIED").contains(status))require(sourceRows==targetRows&&sourceRows==identicalRows,"완료 증적 전체 건수 불일치");
        }
    }
    private static boolean hash(String s){return s!=null&&s.matches("[a-f0-9]{64}");}
    public byte[] sign(PrivateKey key)throws Exception{
        validate();byte[] bytes=JSON.writeValueAsBytes(this);
        Signature sig=Signature.getInstance("Ed25519");sig.initSign(key);sig.update(bytes);
        return JSON.writeValueAsBytes(new Envelope("MIGBOARD-EVIDENCE-1",Base64.getEncoder().encodeToString(bytes),Base64.getEncoder().encodeToString(sig.sign())));
    }
    public static ExecutionEvidence verify(byte[] envelope,PublicKey key)throws Exception{
        require(envelope.length<50_000,"증적 크기 초과");
        var e=JSON.readValue(envelope,Envelope.class);
        require("MIGBOARD-EVIDENCE-1".equals(e.format()),"증적 형식 오류");
        byte[] payload=Base64.getDecoder().decode(e.payload());
        Signature sig=Signature.getInstance("Ed25519");sig.initVerify(key);sig.update(payload);
        require(sig.verify(Base64.getDecoder().decode(e.signature())),"증적 서명 오류");
        var report=JSON.readValue(payload,ExecutionEvidence.class);report.validate();return report;
    }
}
