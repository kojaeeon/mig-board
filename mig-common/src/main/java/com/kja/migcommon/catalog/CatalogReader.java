package com.kja.migcommon.catalog;

import com.kja.migcommon.MappingSpec;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import static com.kja.migcommon.MappingSpec.require;

/** Fixed, bound dictionary queries. No business-table SELECT or DDL. */
public final class CatalogReader {
    private CatalogReader(){}
    private static final int TIMEOUT=60;
    static final class TableBuilder {
        final String name;String comment;
        final List<CatalogSnapshot.Column> cols=new ArrayList<>();
        final Map<String,IndexBuilder> indexes=new TreeMap<>();
        final Map<String,ConstraintBuilder> constraints=new TreeMap<>();
        TableBuilder(String n){name=n;}
        CatalogSnapshot.Table build(){
            var pk=constraints.values().stream().filter(c->"P".equals(c.kind)).map(c->List.copyOf(c.cols.values())).findFirst().orElse(List.of());
            return new CatalogSnapshot.Table(name,comment,List.copyOf(cols),pk,indexes.values().stream().map(i->new CatalogSnapshot.Index(i.name,List.copyOf(i.cols.values()),i.unique)).toList(),
                constraints.values().stream().map(c->new CatalogSnapshot.Constraint(c.name,c.kind,c.status,List.copyOf(c.cols.values()),c.refOwner,c.refConstraint)).toList());
        }
    }
    static final class IndexBuilder {final String name;final boolean unique;final TreeMap<Integer,String> cols=new TreeMap<>();IndexBuilder(String n,boolean u){name=n;unique=u;}}
    static final class ConstraintBuilder {final String name,kind,status,refOwner,refConstraint;final TreeMap<Integer,String> cols=new TreeMap<>();ConstraintBuilder(String n,String k,String s,String ro,String rc){name=n;kind=k;status=s;refOwner=ro;refConstraint=rc;}}
    @FunctionalInterface interface Row {void accept(ResultSet r)throws SQLException;}
    private static void query(Connection c,String sql,String schema,Row consumer)throws SQLException{
        try(PreparedStatement p=c.prepareStatement(sql)){
            p.setQueryTimeout(TIMEOUT);p.setFetchSize(200);p.setString(1,schema);
            try(ResultSet r=p.executeQuery()){int n=0;while(r.next()){require(++n<=CatalogSnapshot.MAX_COLUMNS*2,"메타 조회 건수 제한");consumer.accept(r);}}
        }
    }
    private static Integer number(ResultSet r,String name)throws SQLException{int n=r.getInt(name);return r.wasNull()?null:n;}
    public static CatalogSnapshot capture(Connection c,String profile,MappingSpec.Engine engine,String schema)throws SQLException{
        require(profile.matches("[A-Z][A-Z0-9_]{0,63}"),"프로필 형식 오류");MappingSpec.ident(schema);
        c.setReadOnly(true);c.setAutoCommit(false);
        require(c.getMetaData().getDatabaseProductName().toUpperCase(Locale.ROOT).contains(engine.name()),"JDBC DB 종류 불일치");
        String version=c.getMetaData().getDatabaseProductVersion();
        return readDictionary(c,profile,engine,schema,version);
    }
    static CatalogSnapshot readDictionary(Connection c,String profile,MappingSpec.Engine engine,String schema,String version)throws SQLException{
        // Consistent capture requires a DDL freeze. A failed query aborts the entire snapshot.
        Map<String,TableBuilder> tables=new TreeMap<>();
        query(c,"SELECT TABLE_NAME FROM ALL_TABLES WHERE OWNER=? ORDER BY TABLE_NAME",schema,r->{String n=r.getString(1);require(tables.put(n,new TableBuilder(n))==null&&tables.size()<=CatalogSnapshot.MAX_TABLES,"테이블 중복/수 제한");});
        require(!tables.isEmpty(),"스키마 테이블이 없거나 메타 조회 권한 부족");
        query(c,"SELECT TABLE_NAME,COMMENTS FROM ALL_TAB_COMMENTS WHERE OWNER=?",schema,r->{var t=tables.get(r.getString(1));if(t!=null)t.comment=r.getString(2);});
        Map<String,Map<String,String>> comments=new HashMap<>();
        query(c,"SELECT TABLE_NAME,COLUMN_NAME,COMMENTS FROM ALL_COL_COMMENTS WHERE OWNER=?",schema,r->{if(tables.containsKey(r.getString(1)))comments.computeIfAbsent(r.getString(1),x->new HashMap<>()).put(r.getString(2),r.getString(3));});
        query(c,"SELECT TABLE_NAME,COLUMN_ID,COLUMN_NAME,DATA_TYPE,DATA_LENGTH,CHAR_LENGTH,CHAR_USED,DATA_PRECISION,DATA_SCALE,NULLABLE,DATA_DEFAULT FROM ALL_TAB_COLUMNS WHERE OWNER=? ORDER BY TABLE_NAME,COLUMN_ID",schema,r->{
            String name=r.getString("TABLE_NAME"),col=r.getString("COLUMN_NAME");var t=tables.get(name);if(t==null)return;
            String nullable=r.getString("NULLABLE");require("Y".equals(nullable)||"N".equals(nullable),"NULLABLE 사전 값 오류");
            t.cols.add(new CatalogSnapshot.Column(r.getInt("COLUMN_ID"),col,r.getString("DATA_TYPE"),number(r,"DATA_LENGTH"),number(r,"CHAR_LENGTH"),r.getString("CHAR_USED"),number(r,"DATA_PRECISION"),number(r,"DATA_SCALE"),"Y".equals(nullable),comments.getOrDefault(name,Map.of()).get(col),r.getString("DATA_DEFAULT")));
        });
        query(c,"SELECT TABLE_NAME,CONSTRAINT_NAME,CONSTRAINT_TYPE,STATUS,R_OWNER,R_CONSTRAINT_NAME FROM ALL_CONSTRAINTS WHERE OWNER=? ORDER BY TABLE_NAME,CONSTRAINT_NAME",schema,r->{
            var t=tables.get(r.getString(1));if(t!=null){String n=r.getString(2);require(t.constraints.put(n,new ConstraintBuilder(n,r.getString(3),r.getString(4),r.getString(5),r.getString(6)))==null,"제약조건 중복");}
        });
        query(c,"SELECT TABLE_NAME,CONSTRAINT_NAME,COLUMN_NAME,POSITION FROM ALL_CONS_COLUMNS WHERE OWNER=? ORDER BY TABLE_NAME,CONSTRAINT_NAME,POSITION",schema,r->{
            var t=tables.get(r.getString(1));if(t!=null){var constraint=t.constraints.get(r.getString(2));require(constraint!=null,"제약조건 메타 변경 감지");int pos=r.getInt(4);String column=r.getString(3);
                // Some CHECK constraints report NULL position; preserve column membership in stable query order.
                if(r.wasNull()||pos<=0)pos=constraint.cols.size()+1;
                require(constraint.cols.put(pos,column)==null,"제약조건 순번 중복");}
        });
        query(c,"SELECT I.TABLE_NAME,I.INDEX_NAME,I.UNIQUENESS,C.COLUMN_NAME,C.COLUMN_POSITION FROM ALL_INDEXES I JOIN ALL_IND_COLUMNS C ON C.INDEX_OWNER=I.OWNER AND C.INDEX_NAME=I.INDEX_NAME AND C.TABLE_OWNER=I.TABLE_OWNER AND C.TABLE_NAME=I.TABLE_NAME WHERE I.TABLE_OWNER=? ORDER BY I.TABLE_NAME,I.INDEX_NAME,C.COLUMN_POSITION",schema,r->{
            var t=tables.get(r.getString(1));if(t!=null){
                String n=r.getString(2);boolean unique="UNIQUE".equals(r.getString(3));var i=t.indexes.computeIfAbsent(n,x->new IndexBuilder(x,unique));
                require(i.unique==unique&&i.cols.put(r.getInt(5),r.getString(4))==null,"인덱스 메타 순번 오류");}
        });
        CatalogSnapshot result=new CatalogSnapshot("mig-catalog-1",profile,engine,version,schema,Instant.now().toString(),false,tables.values().stream().map(TableBuilder::build).toList());
        result.validate();c.rollback();return result;
    }
}
