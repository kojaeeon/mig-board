package com.kja.migcommon.catalog;

import com.kja.migcommon.MappingSpec;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.sql.*;
import static org.junit.jupiter.api.Assertions.*;

/** H2 emulates the dictionary views only; actual Oracle/Tibero compatibility remains untested. */
class CatalogReaderTest {
    @Test void loadSnapshotAndRejectMalformedJson()throws Exception{
        var path=Path.of("../examples/catalog/ORACLE_OLD-LEGACY_SALES.json");
        var snapshot=CatalogSnapshot.parse(Files.readAllBytes(path));
        assertEquals("SALES",snapshot.tables().getFirst().name());assertEquals("VARCHAR2(12 BYTE)",snapshot.tables().getFirst().columns().getFirst().declaredType());
        assertEquals(snapshot,CatalogSnapshot.parse(snapshot.bytes()));
        assertThrows(IllegalArgumentException.class,()->CatalogSnapshot.parse("{\"format\":\"mig-catalog-1\",\"format\":\"x\"}".getBytes()));
    }
    @Test void fixedDictionaryQueriesReadOnlyAndMetadataFields()throws Exception{
        try(Connection c=DriverManager.getConnection("jdbc:h2:mem:catalog;MODE=Oracle","sa","");Statement s=c.createStatement()){
            s.execute("CREATE TABLE ALL_TABLES(OWNER VARCHAR(128),TABLE_NAME VARCHAR(128))");
            s.execute("INSERT INTO ALL_TABLES VALUES('SRC','T'),('OTHER','X')");
            s.execute("CREATE TABLE ALL_TAB_COMMENTS(OWNER VARCHAR(128),TABLE_NAME VARCHAR(128),COMMENTS VARCHAR(128))");
            s.execute("INSERT INTO ALL_TAB_COMMENTS VALUES('SRC','T','테이블')");
            s.execute("CREATE TABLE ALL_COL_COMMENTS(OWNER VARCHAR(128),TABLE_NAME VARCHAR(128),COLUMN_NAME VARCHAR(128),COMMENTS VARCHAR(128))");
            s.execute("INSERT INTO ALL_COL_COMMENTS VALUES('SRC','T','ID','고객번호')");
            s.execute("CREATE TABLE ALL_TAB_COLUMNS(OWNER VARCHAR(128),TABLE_NAME VARCHAR(128),COLUMN_ID INTEGER,COLUMN_NAME VARCHAR(128),DATA_TYPE VARCHAR(128),DATA_LENGTH INTEGER,CHAR_LENGTH INTEGER,CHAR_USED CHAR(1),DATA_PRECISION INTEGER,DATA_SCALE INTEGER,NULLABLE CHAR(1),DATA_DEFAULT VARCHAR(128))");
            s.execute("INSERT INTO ALL_TAB_COLUMNS VALUES('SRC','T',1,'ID','VARCHAR2',12,12,'B',NULL,NULL,'N',NULL),('SRC','T',2,'AMT','NUMBER',22,NULL,NULL,18,2,'Y','0'),('OTHER','X',1,'ID','NUMBER',22,NULL,NULL,5,0,'N',NULL)");
            s.execute("CREATE TABLE ALL_CONSTRAINTS(OWNER VARCHAR(128),TABLE_NAME VARCHAR(128),CONSTRAINT_NAME VARCHAR(128),CONSTRAINT_TYPE VARCHAR(8),STATUS VARCHAR(30),R_OWNER VARCHAR(128),R_CONSTRAINT_NAME VARCHAR(128))");
            s.execute("INSERT INTO ALL_CONSTRAINTS VALUES('SRC','T','PK_T','P','ENABLED',NULL,NULL)");
            s.execute("CREATE TABLE ALL_CONS_COLUMNS(OWNER VARCHAR(128),TABLE_NAME VARCHAR(128),CONSTRAINT_NAME VARCHAR(128),COLUMN_NAME VARCHAR(128),POSITION INTEGER)");
            s.execute("INSERT INTO ALL_CONS_COLUMNS VALUES('SRC','T','PK_T','ID',1)");
            s.execute("CREATE TABLE ALL_INDEXES(OWNER VARCHAR(128),TABLE_OWNER VARCHAR(128),TABLE_NAME VARCHAR(128),INDEX_NAME VARCHAR(128),UNIQUENESS VARCHAR(30))");
            s.execute("INSERT INTO ALL_INDEXES VALUES('SRC','SRC','T','IX_T','NONUNIQUE')");
            s.execute("CREATE TABLE ALL_IND_COLUMNS(INDEX_OWNER VARCHAR(128),INDEX_NAME VARCHAR(128),TABLE_OWNER VARCHAR(128),TABLE_NAME VARCHAR(128),COLUMN_NAME VARCHAR(128),COLUMN_POSITION INTEGER)");
            s.execute("INSERT INTO ALL_IND_COLUMNS VALUES('SRC','IX_T','SRC','T','AMT',1)");
            c.setAutoCommit(false);
            var result=CatalogReader.readDictionary(c,"ORACLE_SRC",MappingSpec.Engine.ORACLE,"SRC","synthetic mocked dictionary version");
            assertEquals(1,result.tables().size());var t=result.tables().getFirst();assertEquals("T",t.name());assertEquals("테이블",t.comment());assertEquals(java.util.List.of("ID"),t.primaryKey());assertEquals("고객번호",t.columns().getFirst().comment());assertEquals("0",t.columns().get(1).defaultText());assertEquals("NUMBER(18,2)",t.columns().get(1).declaredType());assertEquals("IX_T",t.indexes().getFirst().name());
            assertThrows(IllegalArgumentException.class,()->CatalogReader.capture(c,"ORACLE_SRC",MappingSpec.Engine.ORACLE,"SRC"));
        }
    }
}
