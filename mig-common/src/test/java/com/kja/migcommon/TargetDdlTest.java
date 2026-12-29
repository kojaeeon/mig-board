package com.kja.migcommon;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.sql.*;
import static org.junit.jupiter.api.Assertions.*;

class TargetDdlTest {
    @Test void generatesActualCreateSqlAndIndexForSyntheticTarget()throws Exception{
        String md=Files.readString(Path.of("../examples/02_oracle_to_tibero_TB_SALES.md"));
        String ddl=TargetDdl.render(MappingSpec.parse(md));
        assertTrue(ddl.contains("CREATE TABLE NEW_SALES.TB_SALES"));assertTrue(ddl.contains("VARCHAR2(12 BYTE)"));assertTrue(ddl.contains("CHECK (STATUS_CD IN ('01', '02', '03'))"));assertTrue(ddl.contains("CREATE INDEX NEW_SALES.IX_TB_SALES_DTM"));
        // H2 compatibility mode doesn't accept Oracle BYTE syntax; normalize only in the isolated smoke.
        try(Connection c=DriverManager.getConnection("jdbc:h2:mem:ddl;MODE=Oracle","sa","");Statement s=c.createStatement()){
            s.execute("CREATE SCHEMA NEW_SALES");
            for(String q:ddl.replace(" BYTE)",")").split(";"))if(!q.isBlank())s.execute(q);
            try(ResultSet r=c.getMetaData().getPrimaryKeys(null,"NEW_SALES","TB_SALES")){assertTrue(r.next());assertEquals("SALES_NO",r.getString("COLUMN_NAME"));}
        }
    }
    @Test void rawSqlAndUnsupportedCheckCannotBecomeDdl()throws Exception{
        String md=Files.readString(Path.of("../examples/02_oracle_to_tibero_TB_SALES.md"));
        assertThrows(IllegalArgumentException.class,()->TargetDdl.render(MappingSpec.parse(md.replace("STATUS_CD IN ('01','02','03')","STATUS_CD IN ('01'); DROP TABLE NEW_SALES.TB_SALES"))));
        assertThrows(IllegalArgumentException.class,()->TargetDdl.render(MappingSpec.parse(md.replace("STATUS_CD IN ('01','02','03')","LENGTH(STATUS_CD)=2"))));
        assertTrue(TargetDdl.render(MappingSpec.parse(md.replace("STATUS_CD IN ('01','02','03')","(STATUS_CD IN ('01','02') OR STATUS_CD = '03') AND AMOUNT >= -100"))).contains("AND AMOUNT >= -100"));
    }
}
