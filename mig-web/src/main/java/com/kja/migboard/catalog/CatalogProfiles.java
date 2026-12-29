package com.kja.migboard.catalog;

import com.kja.migcommon.MappingSpec;
import com.kja.migcommon.catalog.*;
import java.sql.*;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import static com.kja.migcommon.MappingSpec.require;

/** Admin may choose only an operator-configured read-only profile and schema. */
@Component
public class CatalogProfiles {
    public record Selection(String profile,String schema){}
    private final Environment env;
    public CatalogProfiles(Environment env){this.env=env;}
    public List<Selection> selections(){
        List<Selection> result=new ArrayList<>();
        for(String raw:env.getProperty("MIGBOARD_CATALOG_PROFILES","").split(",")){
            String profile=raw.strip();if(profile.isEmpty())continue;
            require(profile.matches("[A-Z][A-Z0-9_]{0,63}"),"메타 연결 프로필 형식 오류");
            for(String sc:env.getProperty("MIG_META_"+profile+"_SCHEMAS","").split(",")){
                String schema=sc.strip();if(!schema.isEmpty())result.add(new Selection(profile,MappingSpec.ident(schema)));
            }
        }
        return result.stream().distinct().toList();
    }
    public CatalogSnapshot capture(String profile,String schema){
        require(selections().contains(new Selection(profile,schema)),"설정된 메타 프로필/스키마만 수집 가능");
        String prefix="MIG_META_"+profile+"_";
        String url=env.getProperty(prefix+"URL"),user=env.getProperty(prefix+"USER"),password=env.getProperty(prefix+"PASSWORD"),type=env.getProperty(prefix+"ENGINE");
        require(url!=null&&user!=null&&password!=null&&type!=null,"운영자 메타 연결 설정 누락");
        MappingSpec.Engine engine;
        try{engine=MappingSpec.Engine.valueOf(type);}catch(Exception e){throw new IllegalArgumentException("메타 DB 종류 설정 오류");}
        require(url.startsWith(engine==MappingSpec.Engine.ORACLE?"jdbc:oracle:thin:@":"jdbc:tibero:thin:@"),"메타 연결 URL/DB 종류 불일치");
        Properties props=new Properties();props.setProperty("user",user);props.setProperty("password",password);
        if(engine==MappingSpec.Engine.ORACLE){props.setProperty("oracle.net.CONNECT_TIMEOUT","5000");props.setProperty("oracle.jdbc.ReadTimeout","60000");}
        try(Connection c=DriverManager.getConnection(url,props)){return CatalogReader.capture(c,profile,engine,schema);}
        catch(SQLException e){throw new IllegalArgumentException("메타 JDBC 연결/사전 조회 실패. 권한·버전·네트워크 확인 필요 (SQLState "+Objects.requireNonNullElse(e.getSQLState(),"unknown")+")");}
    }
}
