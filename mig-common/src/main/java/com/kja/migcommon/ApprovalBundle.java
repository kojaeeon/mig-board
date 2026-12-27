package com.kja.migcommon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/** The platform's approval ledger, not the editable front matter status, is the authority. */
public final class ApprovalBundle {
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    public record Approved(String documentId,int version,String approvedBy,String approvedAt,String mdSha256,String markdown){}
    public record Envelope(String format,String payload,String signature){}
    public static String sha256(byte[] bytes){
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(GeneralSecurityException e){throw new IllegalStateException(e);}
    }
    public static String mdHash(String md){return sha256(md.getBytes(StandardCharsets.UTF_8));}
    public static byte[] sign(Approved a,PrivateKey key)throws Exception{
        validate(a);
        byte[] payload=JSON.writeValueAsBytes(a);
        Signature s=Signature.getInstance("Ed25519");s.initSign(key);s.update(payload);
        return JSON.writeValueAsBytes(new Envelope("MIGBOARD-APPROVAL-1",Base64.getEncoder().encodeToString(payload),Base64.getEncoder().encodeToString(s.sign())));
    }
    public static Approved verify(byte[] bytes,PublicKey key)throws Exception{
        MappingSpec.require(bytes.length<2_000_000,"승인 번들 크기 제한");
        Envelope envelope=JSON.readValue(bytes,Envelope.class);
        MappingSpec.require("MIGBOARD-APPROVAL-1".equals(envelope.format()),"승인 번들 형식 오류");
        byte[] payload=Base64.getDecoder().decode(envelope.payload());
        Signature s=Signature.getInstance("Ed25519");s.initVerify(key);s.update(payload);
        MappingSpec.require(s.verify(Base64.getDecoder().decode(envelope.signature())),"승인 번들 서명 불일치");
        Approved a=JSON.readValue(payload,Approved.class);validate(a);return a;
    }
    static void validate(Approved a){
        UUID.fromString(a.documentId());Instant.parse(a.approvedAt());
        MappingSpec.require(a.version()>0&&a.approvedBy()!=null&&!a.approvedBy().isBlank()&&mdHash(a.markdown()).equals(a.mdSha256()),"승인 메타데이터/해시 오류");
        MappingSpec.parse(a.markdown()).requireReady();
    }
    public static PrivateKey privateKey(Path file)throws Exception{return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(Base64.getMimeDecoder().decode(Files.readString(file))));}
    public static PublicKey publicKey(Path file)throws Exception{return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getMimeDecoder().decode(Files.readString(file))));}
    public static void generateKeys(Path directory)throws Exception{
        Files.createDirectories(directory);
        Path priv=directory.resolve("approval-private.key"),pub=directory.resolve("approval-public.key");
        if(Files.exists(priv)||Files.exists(pub))throw new IllegalStateException("키 파일이 이미 있습니다. 덮어쓰지 않습니다.");
        KeyPair pair=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        try {
            Files.createFile(priv,java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
        } catch(UnsupportedOperationException e){Files.createFile(priv);}
        Files.writeString(priv, Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()),StandardOpenOption.WRITE);
        Files.writeString(pub, Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),StandardOpenOption.CREATE_NEW);
    }
}
