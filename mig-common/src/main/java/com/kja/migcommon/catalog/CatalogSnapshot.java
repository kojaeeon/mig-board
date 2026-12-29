package com.kja.migcommon.catalog;

import com.fasterxml.jackson.databind.*;
import com.kja.migcommon.MappingSpec;
import java.time.Instant;
import java.util.*;
import static com.kja.migcommon.MappingSpec.require;

/** Versioned metadata only; never contains JDBC URLs, credentials or business rows. */
public record CatalogSnapshot(String format,String profile,MappingSpec.Engine engine,String dbVersion,String schema,
                              String capturedAt,boolean lab,List<Table> tables) {
    public static final int MAX_BYTES=12_000_000, MAX_TABLES=5000, MAX_COLUMNS=150_000;
    private static final ObjectMapper JSON=new ObjectMapper().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    public record Column(int ordinal,String name,String dataType,Integer byteLength,Integer charLength,String charUsed,
                         Integer precision,Integer scale,boolean nullable,String comment,String defaultText) {
        public String declaredType(){
            if("VARCHAR2".equals(dataType)&&"B".equals(charUsed)&&byteLength!=null)return "VARCHAR2("+byteLength+" BYTE)";
            if("VARCHAR2".equals(dataType)&&"C".equals(charUsed)&&charLength!=null)return "VARCHAR2("+charLength+" CHAR)";
            if("NUMBER".equals(dataType)&&precision!=null&&scale!=null)return "NUMBER("+precision+","+scale+")";
            if("TIMESTAMP".equals(dataType)&&scale!=null)return "TIMESTAMP("+scale+")";
            return dataType;
        }
        public boolean matches(MappingSpec.Column col){
            MappingSpec.Type t=col.type();
            return nullable==col.nullable()&&switch(t.kind()){
                case TEXT -> "VARCHAR2".equals(dataType)&&("BYTE".equals(t.unit())&&"B".equals(charUsed)&&Objects.equals(byteLength,t.size())||"CHAR".equals(t.unit())&&"C".equals(charUsed)&&Objects.equals(charLength,t.size()));
                case DECIMAL -> "NUMBER".equals(dataType)&&Objects.equals(precision,t.size())&&Objects.equals(scale,t.scale());
                case DATE -> "DATE".equals(dataType);
                case TIMESTAMP -> dataType.equals("TIMESTAMP("+t.scale()+")")||"TIMESTAMP".equals(dataType)&&Objects.equals(scale,t.scale());
            };
        }
    }
    public record Index(String name,List<String> columns,boolean unique){}
    public record Constraint(String name,String kind,String status,List<String> columns,String referenceOwner,String referenceConstraint){}
    public record Table(String name,String comment,List<Column> columns,List<String> primaryKey,List<Index> indexes,List<Constraint> constraints){
        public boolean hasForeignKeys(){return constraints.stream().anyMatch(c->c.kind().equals("R"));}
    }

    public void validate(){
        require("mig-catalog-1".equals(format)&&profile!=null&&profile.matches("[A-Z][A-Z0-9_]{0,63}")&&engine!=null,"메타 프로필/포맷 오류");
        MappingSpec.ident(schema);
        require(lab?dbVersion==null:dbVersion!=null&&!dbVersion.isBlank()&&dbVersion.length()<=1000,"DB 정확한 JDBC 버전 필요");
        try{Instant.parse(capturedAt);}catch(Exception e){throw new IllegalArgumentException("메타 추출 시각 형식 오류");}
        require(tables!=null&&tables.size()<=MAX_TABLES,"테이블 수 제한");
        Set<String> names=new HashSet<>();long n=0;
        for(Table t:tables){
            name(t.name());require(names.add(t.name()),"중복 테이블");text(t.comment(),8000,"테이블 주석");
            require(t.columns()!=null&&!t.columns().isEmpty()&&t.columns().size()<=2000,"컬럼 수 오류");
            Set<String> cols=new HashSet<>();Set<Integer> ord=new HashSet<>();
            for(Column c:t.columns()){
                name(c.name());require(c.ordinal()>0&&ord.add(c.ordinal())&&cols.add(c.name()),"중복 컬럼/순번");
                require(c.dataType()!=null&&!c.dataType().isBlank()&&c.dataType().length()<=128,"물리 타입 오류");
                require(c.charUsed()==null||Set.of("B","C").contains(c.charUsed()),"CHAR_USED 형식 오류");
                for(Integer v:Arrays.asList(c.byteLength(),c.charLength(),c.precision()))require(v==null||v>=0,"길이/정밀도 형식 오류");
                text(c.comment(),8000,"컬럼 주석");text(c.defaultText(),16000,"기본값");
                n++;
            }
            require(n<=MAX_COLUMNS,"전체 컬럼 수 제한");
            require(t.primaryKey()!=null&&cols.containsAll(t.primaryKey())&&new HashSet<>(t.primaryKey()).size()==t.primaryKey().size(),"PK 컬럼 오류");
            require(t.indexes()!=null&&t.indexes().size()<=2000,"인덱스 목록 오류");
            Set<String> indexNames=new HashSet<>();
            for(Index i:t.indexes()){name(i.name());require(indexNames.add(i.name())&&i.columns()!=null&&!i.columns().isEmpty(),"인덱스 중복/컬럼 누락");i.columns().forEach(CatalogSnapshot::name);}
            require(t.constraints()!=null&&t.constraints().size()<=4000,"제약조건 목록 오류");
            Set<String> constraintNames=new HashSet<>();
            for(Constraint c:t.constraints()){name(c.name());require(constraintNames.add(c.name())&&c.kind()!=null&&c.kind().length()<=8&&c.status()!=null&&c.status().length()<=30&&c.columns()!=null,"제약조건 형식 오류");c.columns().forEach(CatalogSnapshot::name);if(c.referenceOwner()!=null)name(c.referenceOwner());if(c.referenceConstraint()!=null)name(c.referenceConstraint());}
            // Cross-check the primary-key list against the actual reported PK constraint.
            var p=t.constraints().stream().filter(c->c.kind().equals("P")).toList();
            require(p.size()<=1&&(p.isEmpty()?t.primaryKey().isEmpty():p.getFirst().columns().equals(t.primaryKey())),"PK 제약조건 목록 불일치");
        }
    }
    private static void name(String v){require(v!=null&&!v.isBlank()&&v.length()<=128&&v.chars().noneMatch(Character::isISOControl),"카탈로그 식별자 오류");}
    private static void text(String v,int max,String label){require(v==null||v.length()<=max,label+" 길이 제한");}
    public byte[] bytes(){validate();try{return JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(this);}catch(Exception e){throw new IllegalArgumentException("메타 JSON 생성 실패");}}
    public static CatalogSnapshot parse(byte[] bytes){
        require(bytes!=null&&bytes.length<=MAX_BYTES,"카탈로그 파일 크기 제한");
        try{CatalogSnapshot s=JSON.readValue(bytes,CatalogSnapshot.class);s.validate();return s;}
        catch(java.io.IOException e){throw new IllegalArgumentException("카탈로그 JSON 형식 오류");}
        catch(NullPointerException e){throw new IllegalArgumentException("카탈로그 필수값 누락");}
    }
    public static String tableJson(Table t){try{return JSON.writeValueAsString(t);}catch(Exception e){throw new IllegalStateException("테이블 정의 저장 실패");}}
    public static Table readTable(String json){try{return JSON.readValue(json,Table.class);}catch(Exception e){throw new IllegalStateException("저장된 테이블 정의 오류");}}
}
