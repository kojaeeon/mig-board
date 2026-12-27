package com.kja.migbatch;

import com.kja.migcommon.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.nio.ByteBuffer;
import java.sql.*;
import java.util.*;
import static com.kja.migcommon.MappingSpec.require;

/** A full frozen-source pass. Records no identifying values. A matching count alone is never sufficient. */
final class MigrationScan {
    record Result(long sourceRows,long targetRows,long identicalRows,String expectedSha256){}
    static Result scan(MappingSpec spec,DbProfile source,DbProfile target,boolean allowExisting)throws Exception{
        JdbcRows.verifySchema(source,spec.source());JdbcRows.verifySchema(target,spec.target());JdbcRows.verifyTargetNoTriggers(target,spec.target());
        long targetCount=JdbcRows.count(target.dataSource(),spec.target());
        require(allowExisting||targetCount==0,"신규 실행은 빈 대상만 허용");
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        TransformEngine engine=new TransformEngine(spec);
        long count=0,matched=0;
        try(var cursor=new JdbcRows.Cursor(source,spec.source());
            Connection tc=target.dataSource().getConnection();
            PreparedStatement find=JdbcRows.lookup(tc,spec.target())){
            tc.setReadOnly(true);
            Map<String,Object> next;
            while((next=cursor.next())!=null){
                Map<String,Object> expected=engine.transform(next);
                JdbcRows.verifyLength(tc,target.lab(),spec.target(),expected);
                update(digest,spec,expected);
                if(allowExisting){
                    Map<String,Object> actual=JdbcRows.find(find,spec.target(),expected);
                    if(actual!=null){require(actual.equals(expected),"대상 기존행 불일치 (수정/덮어쓰기 금지)");matched++;}
                }
                count++;
            }
        }
        require(matched==targetCount,"대상에 원본 대응이 없는 행 존재 또는 동시 변경");
        require(JdbcRows.count(target.dataSource(),spec.target())==targetCount,"검증 중 대상 변경 감지");
        return new Result(count,targetCount,matched,HexFormat.of().formatHex(digest.digest()));
    }
    static void update(MessageDigest md,MappingSpec spec,Map<String,Object> row){
        for(var c:spec.target().columns()){
            Object value=row.get(c.name());
            if(value==null){md.update((byte)0);continue;}
            md.update((byte)1);byte[] bytes=value.toString().getBytes(StandardCharsets.UTF_8);
            md.update(ByteBuffer.allocate(4).putInt(bytes.length).array());md.update(bytes);
        }
    }
}
