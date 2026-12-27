package com.kja.migbatch;

import com.kja.migcommon.MappingSpec;
import com.kja.migcommon.MappingSpec.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DataSourceUtils;
import static com.kja.migcommon.MappingSpec.require;

/** Adapter for the common scalar Oracle/Tibero contract. H2 is an explicit synthetic lab. */
final class JdbcRows {
    private JdbcRows(){}
    static final int TIMEOUT=120;
    static String names(Table t){return String.join(",",t.columns().stream().map(Column::name).toList());}
    static String select(Table t){return "SELECT "+names(t)+" FROM "+t.qualified()+" ORDER BY "+String.join(",",t.pk());}
    static Calendar utc(){return Calendar.getInstance(TimeZone.getTimeZone("UTC"));}
    static Map<String,Object> row(ResultSet rs,Table t)throws SQLException{
        Map<String,Object> result=new LinkedHashMap<>();
        for(Column c:t.columns()){
            Object v=switch(c.type().kind()){
                case TEXT -> rs.getString(c.name());
                case DECIMAL -> rs.getBigDecimal(c.name());
                case DATE,TIMESTAMP -> {Timestamp x=rs.getTimestamp(c.name(),utc());yield x==null?null:LocalDateTime.ofInstant(x.toInstant(),ZoneOffset.UTC);}
            };
            result.put(c.name(),v);
        }
        return result;
    }
    static void bind(PreparedStatement ps,int idx,Column c,Object value)throws SQLException{
        if(value==null){
            int type=switch(c.type().kind()){case TEXT->Types.VARCHAR;case DECIMAL->Types.NUMERIC;case DATE,TIMESTAMP->Types.TIMESTAMP;};
            ps.setNull(idx,type);
        }else switch(c.type().kind()){
            case TEXT -> ps.setString(idx,(String)value);
            case DECIMAL -> ps.setBigDecimal(idx,(java.math.BigDecimal)value);
            case DATE,TIMESTAMP -> ps.setTimestamp(idx,Timestamp.from(((LocalDateTime)value).toInstant(ZoneOffset.UTC)),utc());
        }
    }
    static void verifySchema(DbProfile profile,Table table)throws SQLException{
        try(Connection c=profile.dataSource().getConnection()){
            if(!profile.lab()){
                String product=c.getMetaData().getDatabaseProductName(), version=c.getMetaData().getDatabaseProductVersion();
                require(product.toUpperCase(Locale.ROOT).contains(table.engine().name()),"DB 종류 불일치");
                require(table.version()!=null&&table.version().equals(version),"실제 JDBC DB 버전 일치 확인 필요: "+table.qualified());
                verifyDictionary(c,table);
            }
            else verifyLabColumns(c,table);
            TreeMap<Short,String> pk=new TreeMap<>();
            try(ResultSet r=c.getMetaData().getPrimaryKeys(null,table.schema(),table.name())){
                while(r.next())pk.put(r.getShort("KEY_SEQ"),r.getString("COLUMN_NAME"));
            }
            require(List.copyOf(pk.values()).equals(table.pk()),"실제 PK 구조 불일치: "+table.qualified());
            try(ResultSet rs=c.getMetaData().getImportedKeys(null,table.schema(),table.name())){
                require(!rs.next(),"FK가 있는 테이블은 현재 실행 범위 외");
            }
            verifyIndexes(c,table);
            verifyChecks(c,table,profile.lab());
        }
    }
    private static void verifyIndexes(Connection c,Table t)throws SQLException{
        Map<String,TreeMap<Short,String>> cols=new HashMap<>();Map<String,Boolean> unique=new HashMap<>();
        try(ResultSet r=c.getMetaData().getIndexInfo(null,t.schema(),t.name(),false,false)){
            while(r.next()){
                String name=r.getString("INDEX_NAME"),col=r.getString("COLUMN_NAME");
                if(name==null||col==null)continue;
                cols.computeIfAbsent(name,k->new TreeMap<>()).put(r.getShort("ORDINAL_POSITION"),col);
                unique.put(name,!r.getBoolean("NON_UNIQUE"));
            }
        }
        for(Index idx:t.indexes()){
            require(cols.containsKey(idx.name())&&List.copyOf(cols.get(idx.name()).values()).equals(idx.columns())&&unique.get(idx.name())==idx.unique(),"인덱스 계약 불일치: "+idx.name());
        }
    }
    private static void verifyChecks(Connection c,Table t,boolean lab)throws SQLException{
        // Expression equivalence is intentionally a DBA review; the minimum named enabled constraints are verified.
        if(t.checks().isEmpty())return;
        String sql=lab?"SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA=? AND TABLE_NAME=? AND CONSTRAINT_TYPE='CHECK'":"SELECT CONSTRAINT_NAME FROM ALL_CONSTRAINTS WHERE OWNER=? AND TABLE_NAME=? AND CONSTRAINT_TYPE='C' AND STATUS='ENABLED'";
        Set<String> names=new HashSet<>();
        try(PreparedStatement p=c.prepareStatement(sql)){
            p.setQueryTimeout(TIMEOUT);p.setString(1,t.schema());p.setString(2,t.name());
            try(ResultSet r=p.executeQuery()){while(r.next())names.add(r.getString(1));}
        }
        for(Check ch:t.checks())require(names.contains(ch.name()),"CHECK 제약조건 누락/비활성: "+ch.name());
    }
    static void verifyTargetNoTriggers(DbProfile target,Table t)throws SQLException{
        if(target.lab())return;
        try(Connection c=target.dataSource().getConnection();PreparedStatement p=c.prepareStatement("SELECT COUNT(*) FROM ALL_TRIGGERS WHERE TABLE_OWNER=? AND TABLE_NAME=? AND STATUS='ENABLED'")){
            p.setQueryTimeout(TIMEOUT);p.setString(1,t.schema());p.setString(2,t.name());
            try(ResultSet rs=p.executeQuery()){require(rs.next()&&rs.getLong(1)==0,"대상 활성 트리거 존재. DBA 검토 필요");}
        }
    }
    private static void verifyDictionary(Connection c,Table table)throws SQLException{
        // Oracle/Tibero dictionary contract. Missing privileges/unsupported metadata fail closed.
        String sql="SELECT COLUMN_NAME,DATA_TYPE,DATA_LENGTH,DATA_PRECISION,DATA_SCALE,CHAR_USED,CHAR_LENGTH,NULLABLE FROM ALL_TAB_COLUMNS WHERE OWNER=? AND TABLE_NAME=?";
        Set<String> seen=new HashSet<>();
        try(PreparedStatement s=c.prepareStatement(sql)){
            s.setQueryTimeout(TIMEOUT);s.setString(1,table.schema());s.setString(2,table.name());
            try(ResultSet r=s.executeQuery()){
                while(r.next()){
                    String name=r.getString(1);Column col=table.column(name);Type t=col.type();seen.add(name);
                    String type=r.getString(2);boolean ok=switch(t.kind()){
                        case TEXT -> "VARCHAR2".equals(type)&&((t.unit().equals("BYTE")&&"B".equals(r.getString(6))&&r.getInt(3)==t.size())||(t.unit().equals("CHAR")&&"C".equals(r.getString(6))&&r.getInt(7)==t.size()));
                        case DECIMAL -> "NUMBER".equals(type)&&r.getInt(4)==t.size()&&r.getInt(5)==t.scale();
                        case DATE -> "DATE".equals(type);
                        case TIMESTAMP -> type.equals("TIMESTAMP("+t.scale()+")")||("TIMESTAMP".equals(type)&&r.getInt(5)==t.scale());
                    };
                    require(ok&&col.nullable()=="Y".equals(r.getString(8)),"실제 컬럼 타입/NULL 불일치: "+name);
                }
            }
        }
        require(seen.size()==table.columns().size(),"실제 컬럼 수 불일치: "+table.qualified());
    }
    private static void verifyLabColumns(Connection c,Table table)throws SQLException{
        Set<String> seen=new HashSet<>();
        try(ResultSet r=c.getMetaData().getColumns(null,table.schema(),table.name(),null)){
            while(r.next()){
                String name=r.getString("COLUMN_NAME");Column col=table.column(name);Type t=col.type();seen.add(name);
                int kind=r.getInt("DATA_TYPE"),size=r.getInt("COLUMN_SIZE"),scale=r.getInt("DECIMAL_DIGITS");
                boolean ok=switch(t.kind()){
                    case TEXT -> kind==Types.VARCHAR&&size==t.size();
                    case DECIMAL -> (kind==Types.NUMERIC||kind==Types.DECIMAL)&&size==t.size()&&scale==t.scale();
                    case DATE -> kind==Types.DATE||kind==Types.TIMESTAMP;
                    case TIMESTAMP -> kind==Types.TIMESTAMP&&scale==t.scale();
                };
                require(ok&&col.nullable()==(r.getInt("NULLABLE")==DatabaseMetaData.columnNullable),"실습 컬럼 구조 불일치: "+name);
            }
        }
        require(seen.size()==table.columns().size(),"실습 컬럼 수 불일치");
    }
    static long count(DataSource ds,Table t)throws SQLException{
        try(Connection c=ds.getConnection();Statement s=c.createStatement()){
            s.setQueryTimeout(TIMEOUT);
            try(ResultSet r=s.executeQuery("SELECT COUNT(*) FROM "+t.qualified())){r.next();return r.getLong(1);}
        }
    }
    static PreparedStatement lookup(Connection c,Table target)throws SQLException{
        String where=String.join(" AND ",target.pk().stream().map(x->x+"=?").toList());
        PreparedStatement p=c.prepareStatement("SELECT "+names(target)+" FROM "+target.qualified()+" WHERE "+where);p.setQueryTimeout(TIMEOUT);return p;
    }
    static Map<String,Object> find(PreparedStatement ps,Table target,Map<String,Object> row)throws SQLException{
        int i=1;for(String k:target.pk())bind(ps,i++,target.column(k),row.get(k));
        try(ResultSet rs=ps.executeQuery()){
            if(!rs.next())return null;
            Map<String,Object> actual=row(rs,target);
            require(!rs.next(),"대상 PK 중복");
            for(Column col:target.columns())actual.put(col.name(),col.type().normalize(actual.get(col.name())));
            return actual;
        }
    }
    static PreparedStatement insert(Connection c,Table t)throws SQLException{
        PreparedStatement ps=c.prepareStatement("INSERT INTO "+t.qualified()+" ("+names(t)+") VALUES ("+String.join(",",Collections.nCopies(t.columns().size(),"?"))+")");
        ps.setQueryTimeout(TIMEOUT);return ps;
    }
    static void add(PreparedStatement ps,Table t,Map<String,Object> row)throws SQLException{
        int i=1;for(Column col:t.columns())bind(ps,i++,col,row.get(col.name()));ps.addBatch();
    }
    static void verifyLength(Connection target,boolean lab,Table table,Map<String,Object> row)throws SQLException{
        for(Column col:table.columns()){
            if(col.type().kind()!=Kind.TEXT||row.get(col.name())==null)continue;
            String value=(String)row.get(col.name());
            if(lab){
                if("BYTE".equals(col.type().unit()))require(value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=col.type().size(),"대상 BYTE 길이 초과: "+col.name());
            }else{
                // Round-trip via target encoding and actual target byte length.
                try(PreparedStatement ps=target.prepareStatement("SELECT LENGTHB(?), ? FROM DUAL")){
                    ps.setQueryTimeout(TIMEOUT);ps.setString(1,value);ps.setString(2,value);
                    try(ResultSet rs=ps.executeQuery()){
                        require(rs.next()&&value.equals(rs.getString(2)),"대상 문자셋 왕복 불일치: "+col.name());
                        if("BYTE".equals(col.type().unit()))require(rs.getInt(1)<=col.type().size(),"대상 BYTE 길이 초과: "+col.name());
                    }
                }
            }
        }
    }
    static final class Cursor implements AutoCloseable {
        private final Connection conn;private Statement stmt;private ResultSet rs;private final Table table;
        Cursor(DbProfile profile,Table table)throws SQLException{
            this.table=table;conn=profile.dataSource().getConnection();
            try{
                conn.setReadOnly(true);
                stmt=conn.createStatement(ResultSet.TYPE_FORWARD_ONLY,ResultSet.CONCUR_READ_ONLY);
                stmt.setFetchSize(500);stmt.setQueryTimeout(TIMEOUT);rs=stmt.executeQuery(select(table));
            }catch(SQLException ex){close();throw ex;}
        }
        Map<String,Object> next()throws SQLException{return rs.next()?row(rs,table):null;}
        public void close()throws SQLException{
            try{if(rs!=null)rs.close();}finally{try{if(stmt!=null)stmt.close();}finally{conn.close();}}
        }
    }
}
