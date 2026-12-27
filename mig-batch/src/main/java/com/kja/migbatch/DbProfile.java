package com.kja.migbatch;

import com.kja.migcommon.MappingSpec.Table;
import com.kja.migcommon.ApprovalBundle;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import javax.sql.DataSource;
import static com.kja.migcommon.MappingSpec.require;

/** Connections come from operator-owned environment profiles, never from an MD or web input. */
record DbProfile(DataSource dataSource,String fingerprint,boolean lab) {
    static DbProfile from(Table table,Map<String,String> env,boolean lab){
        String prefix="MIG_"+table.profile()+"_";
        String url=env.get(prefix+"URL"), user=env.get(prefix+"USER"), password=env.get(prefix+"PASSWORD");
        require(url!=null&&user!=null&&password!=null,"연결 환경 변수 누락: "+prefix+"URL/USER/PASSWORD");
        String driver;
        if(lab){
            require(url.startsWith("jdbc:h2:file:")&&url.endsWith(";MODE=Oracle")&&!url.substring("jdbc:h2:file:".length(),url.length()-";MODE=Oracle".length()).contains(";"),"lab은 로컬 H2 파일 Oracle 모드만 지원");
            driver="org.h2.Driver";
        }else{
            String start=table.engine()==com.kja.migcommon.MappingSpec.Engine.ORACLE?"jdbc:oracle:thin:@":"jdbc:tibero:thin:@";
            require(url.startsWith(start),"DB 엔진과 JDBC URL 불일치");
            driver=table.engine()==com.kja.migcommon.MappingSpec.Engine.ORACLE?"oracle.jdbc.OracleDriver":"com.tmax.tibero.jdbc.TbDriver";
        }
        DriverManagerDataSource ds=new DriverManagerDataSource();
        ds.setDriverClassName(driver);ds.setUrl(url);ds.setUsername(user);ds.setPassword(password);
        return new DbProfile(ds,ApprovalBundle.sha256((url+"\n"+user+"\n"+table.qualified()).getBytes(StandardCharsets.UTF_8)),lab);
    }
}
