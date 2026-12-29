package com.kja.migcommon;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Versioned, declarative subset. Never interprets Markdown or YAML values as SQL. */
public record MappingSpec(String id, String title, String track, Table source, Table target,
                          List<Rule> rules, List<KeyPair> keys, Map<String, Parameter> parameters, String formatVersion, Map<String,String> exclusions) {
    public static final int MAX_MD = 262_144;
    public enum Engine { ORACLE, TIBERO }
    public enum Kind { TEXT, DECIMAL, DATE, TIMESTAMP }
    public enum Op { COPY, CAST, CODE_MAP, PARAMETER, CONSTANT, CONCAT, SPLIT, SUBSTRING, TRIM, REPLACE, LPAD, RPAD, UPPER, LOWER, ADD, SUBTRACT, MULTIPLY, DIVIDE, ROUND, DATE_PARSE, DATE_FORMAT, DATE_ADD, LOOKUP, COALESCE, CASE, NULLIF, DEFAULT }
    public enum NullPolicy { REJECT, PRESERVE, DEFAULT }
    public record Type(Kind kind, int size, int scale, String unit) {
        private static final Pattern TEXT = Pattern.compile("VARCHAR2\\(([1-9][0-9]{0,3})\\)");
        private static final Pattern NUM = Pattern.compile("NUMBER\\(([1-9][0-9]?),([0-9]{1,2})\\)");
        private static final Pattern TS = Pattern.compile("TIMESTAMP\\(([0-9])\\)");
        public static Type parse(String t, String unit) {
            var m = TEXT.matcher(t);
            if (m.matches()) {
                require(unit!=null && Set.of("BYTE","CHAR").contains(unit), "VARCHAR2 길이 기준 BYTE/CHAR 필요");
                int n = Integer.parseInt(m.group(1)); require(n <= 4000,"VARCHAR2 4000 이하만 지원");
                return new Type(Kind.TEXT,n,0,unit);
            }
            m = NUM.matcher(t);
            if (m.matches()) {
                int p=Integer.parseInt(m.group(1)), s=Integer.parseInt(m.group(2));
                require(p<=38 && s<=p && unit==null,"NUMBER 정밀도/스케일 오류");
                return new Type(Kind.DECIMAL,p,s,null);
            }
            require(unit==null,"문자형 외 길이 기준 미지원");
            if ("DATE".equals(t)) return new Type(Kind.DATE,0,0,null);
            m=TS.matcher(t);
            if (m.matches()) return new Type(Kind.TIMESTAMP,0,Integer.parseInt(m.group(1)),null);
            throw fail("지원하지 않는 타입: "+t);
        }
        public String sql() { return switch(kind) {
            case TEXT -> "VARCHAR2("+size+" "+unit+")";
            case DECIMAL -> "NUMBER("+size+","+scale+")";
            case DATE -> "DATE";
            case TIMESTAMP -> "TIMESTAMP("+scale+")";
        }; }
        public Object normalize(Object value) {
            if(value==null) return null;
            return switch(kind) {
                case TEXT -> { require(value instanceof String,"문자열 형식 오류");
                    String s=(String)value;
                    require(!s.isEmpty() && s.codePointCount(0,s.length())<=size,"문자 길이 또는 빈 문자열 오류");
                    yield s; }
                case DECIMAL -> {
                    require(value instanceof BigDecimal,"Decimal 형식 오류");
                    BigDecimal n;
                    try { n=((BigDecimal)value).setScale(scale,java.math.RoundingMode.UNNECESSARY); }
                    catch (ArithmeticException e) {throw fail("숫자 정밀도 손실");}
                    require(n.precision()<=size,"숫자 범위 초과");
                    yield n;
                }
                case DATE, TIMESTAMP -> {
                    require(value instanceof LocalDateTime,"일시 형식 오류");
                    LocalDateTime t=(LocalDateTime)value;
                    int digits=kind==Kind.DATE?0:scale;
                    require(t.getNano()%(int)Math.pow(10,9-digits)==0,"일시 정밀도 손실");
                    yield t;
                }
            };
        }
    }
    public record Column(String name, Type type, boolean nullable, String comment) {}
    public record Index(String name,List<String> columns,boolean unique) {}
    public record Check(String name,String expression) {}
    public record Table(String profile,Engine engine,String version,String schema,String name,List<Column> columns,List<String> pk,List<Index> indexes,List<Check> checks) {
        public String qualified() {return schema+"."+name;}
        public Column column(String name) {return columns.stream().filter(c->c.name.equals(name)).findFirst().orElseThrow(()->fail("정의되지 않은 컬럼: "+name));}
    }
    public record KeyPair(String source,String target) {}
    public record Parameter(Type type,Object value) {}
    public record Rule(String id,String source,String target,Op op,NullPolicy nullPolicy,Map<String,String> values,String parameter,String note,
                       List<String> sources,List<String> targets,Map<String,Object> options,boolean automatic,boolean extended) {
        public Rule(String id,String source,String target,Op op,NullPolicy nullPolicy,Map<String,String> values,String parameter,String note){
            this(id,source,target,op,nullPolicy,values,parameter,note,source==null?List.of():List.of(source),List.of(target),Map.of(),false,false);
        }
        public String detail(){
            return parameter!=null?parameter:extended?options.toString():values.isEmpty()?"":new TreeMap<>(values).toString();
        }
    }

    public static MappingSpec parse(String markdown) {return parse(markdown,MAX_MD);}
    // Only server-generated derived documents use the larger bound; uploads and execution bundles retain MAX_MD.
    static MappingSpec parseDerived(String markdown){return parse(markdown,2_097_152);}
    private static MappingSpec parse(String markdown,int maxLength) {
        require(markdown!=null && markdown.length()<=maxLength,"MD 크기 제한 초과");
        String text=markdown.replace("\r\n","\n");
        require(text.startsWith("---\n"),"MD YAML 프론트메터 필요");
        int end=text.indexOf("\n---\n",4);
        require(end>4,"프론트메터 종료 구분자 필요");
        LoaderOptions opts=new LoaderOptions();
        opts.setAllowDuplicateKeys(false); opts.setMaxAliasesForCollections(0);
        opts.setCodePointLimit(maxLength); opts.setNestingDepthLimit(20);
        Map<String,Object> root;
        try {root=map(new Yaml(new SafeConstructor(opts)).load(text.substring(4,end)));}
        catch(RuntimeException e) {throw fail("YAML 형식 오류 또는 중복 키");}
        String format=string(root,"format_version");
        require(Set.of("1.0","1.1").contains(format),"지원하지 않는 format_version");
        String id=string(root,"id"), title=string(root,"title"), track=string(root,"track");
        require(id.matches("[A-Za-z0-9_-]{1,80}") && title.length()<=200,"문서 ID/제목 형식 오류");
        Table source=table(map(root.get("source"))),target=table(map(root.get("target")));
        require(!source.profile.equals(target.profile),"원본/대상 프로필 분리 필요");
        require(target.engine==Engine.TIBERO && ((track.equals("ORACLE_TIBERO")&&source.engine==Engine.ORACLE)||(track.equals("TIBERO_UPGRADE")&&source.engine==Engine.TIBERO)),"트랙과 DB 종류 불일치");
        var migration=map(root.get("migration"));
        keysOnly(migration,Set.of("mode","strategy","source_freeze","target_policy","reject_policy","parameters"));
        require("FULL".equals(string(migration,"mode")) && "REQUIRED".equals(string(migration,"source_freeze"))
            && "EMPTY_TARGET".equals(string(migration,"target_policy")) && "BLOCK_CUTOVER".equals(string(migration,"reject_policy")),"FULL/동결/빈 대상/오류 차단 정책만 지원");
        // The selection and operations are intentionally closed: no arbitrary SQL, JOIN, filter or execution script.
        var m=map(root.get("mapping"));
        keysOnly(m,format.equals("1.1")?Set.of("cardinality","selection","key_pairs","rules","unmapped_source","default","lookups"):Set.of("cardinality","selection","key_pairs","rules","unmapped_source"));
        require("ONE_TO_ONE".equals(string(m,"cardinality")) && "ALL_ROWS".equals(string(m,"selection")),"1:1 전체 이관만 지원");
        var params=new LinkedHashMap<String,Parameter>();
        for(var e:map(migration.get("parameters")).entrySet()){
            require(e.getKey().matches("[a-z][a-z0-9_]{0,63}"),"파라미터 이름 오류");
            var p=map(e.getValue()); Type type=Type.parse(string(p,"type"),optional(p,"length_unit"));
            Object v=p.get("value");
            if(v!=null) {
                require(v instanceof String,"파라미터 값은 따옴표 문자열로 기재");
                v=switch(type.kind){
                    case TEXT -> v;
                    case DECIMAL -> new BigDecimal((String)v);
                    case DATE,TIMESTAMP -> LocalDateTime.parse(((String)v).replace(' ','T'));
                };
                v=type.normalize(v);
            }
            params.put(e.getKey(),new Parameter(type,v));
        }
        List<Rule> rules=new ArrayList<>();
        Set<String> ids=new HashSet<>(),usedTargets=new HashSet<>(),usedSources=new HashSet<>();
        if(format.equals("1.1")) {
            rules.addAll(ExtendedRules.parse(m,source,target,params));
            for(Rule r:rules){require(ids.add(r.id()),"중복 규칙 ID"); usedSources.addAll(r.sources());for(String d:r.targets())require(usedTargets.add(d),"중복 대상 컬럼");}
        }else for(Object item:list(m,"rules")){
            var r=map(item);
            keysOnly(r,Set.of("id","source","target","op","null_policy","note","values","parameter","target_type","overflow_policy","rounding_policy","unmapped_policy"));
            String rid=string(r,"id"), src=optional(r,"source"), dst=ident(string(r,"target"));
            require(rid.matches("[A-Za-z0-9_-]{1,80}") && ids.add(rid)&&usedTargets.add(dst),"중복 규칙/대상 컬럼");
            Op op=enumeration(Op.class,string(r,"op")); NullPolicy np=enumeration(NullPolicy.class,string(r,"null_policy"));
            require(Set.of(Op.COPY,Op.CAST,Op.CODE_MAP,Op.PARAMETER).contains(op)&&np!=NullPolicy.DEFAULT,"format 1.0 규칙 범위 초과");
            Column dc=target.column(dst),sc=src==null?null:source.column(ident(src));
            require((op==Op.PARAMETER)==(src==null),"PARAMETER 원본은 null, 나머지는 컬럼 필수");
            if(sc!=null) usedSources.add(src);
            require(dc.nullable||np==NullPolicy.REJECT,"NOT NULL 컬럼은 REJECT 정책 필요");
            require(!r.containsKey("values")||op==Op.CODE_MAP,"values는 CODE_MAP 전용");
            require(!r.containsKey("parameter")||op==Op.PARAMETER,"parameter는 PARAMETER 전용");
            require(!r.containsKey("target_type")||op==Op.CAST,"target_type은 CAST 전용");
            if(r.containsKey("overflow_policy"))require("REJECT".equals(string(r,"overflow_policy")),"overflow REJECT만 지원");
            if(r.containsKey("rounding_policy"))require("REJECT_IF_PRECISION_LOSS".equals(string(r,"rounding_policy")),"손실 없는 숫자 변환만 지원");
            var values=new LinkedHashMap<String,String>(); String param=null;
            switch(op){
                case COPY -> require(sc.type.kind==dc.type.kind,"COPY 타입 계열 불일치");
                case CAST -> {
                    require(sc.type.kind==Kind.DECIMAL && dc.type.kind==Kind.DECIMAL,"CAST는 NUMBER만 지원");
                    require(Type.parse(string(r,"target_type"),null).equals(dc.type),"CAST 대상 타입 불일치");
                }
                case CODE_MAP -> {
                    require(sc.type.kind==Kind.TEXT && dc.type.kind==Kind.TEXT && "REJECT".equals(string(r,"unmapped_policy")),"CODE_MAP 문자형/미매핑 REJECT 필요");
                    for(var e:map(r.get("values")).entrySet()){
                        require(e.getValue() instanceof String,"코드 매핑 값은 따옴표 문자열 필요");
                        sc.type.normalize(e.getKey()); dc.type.normalize(e.getValue());
                        values.put(e.getKey(),(String)e.getValue());
                    }
                    require(!values.isEmpty(),"코드 매핑 목록 필요");
                }
                case PARAMETER -> {
                    param=string(r,"parameter");
                    require(params.containsKey(param)&&params.get(param).type.equals(dc.type),"파라미터 타입 불일치");
                }
                default -> throw fail("format 1.0 미지원 규칙");
            }
            rules.add(new Rule(rid,src,dst,op,np,Map.copyOf(values),param,optional(r,"note")));
        }
        require(usedTargets.size()==target.columns.size(),"대상 컬럼 누락: "+target.columns.stream().map(Column::name).filter(n->!usedTargets.contains(n)).limit(10).toList());
        Map<String,String> exclusions=new LinkedHashMap<>();
        for(Object item:list(m,"unmapped_source")){
            var u=map(item); String n=ident(string(u,"source")); source.column(n);
            require("EXCLUDE".equals(string(u,"disposition")) && Boolean.TRUE.equals(u.get("approval_required"))
                && !string(u,"reason").isBlank() && usedSources.add(n),"미매핑 원본은 사유와 승인 필요");
            exclusions.put(n,string(u,"reason"));
        }
        require(usedSources.size()==source.columns.size(),"원본 컬럼 누락 또는 제외 사유 누락: "+source.columns.stream().map(Column::name).filter(n->!usedSources.contains(n)).limit(10).toList());
        List<KeyPair> keys=new ArrayList<>();
        for(Object item:list(m,"key_pairs")){
            var k=map(item);String a=ident(string(k,"source")),b=ident(string(k,"target"));
            require(rules.stream().anyMatch(r->r.sources.equals(List.of(a))&&r.targets.equals(List.of(b))&&r.op==Op.COPY&&r.nullPolicy==NullPolicy.REJECT&&(!r.extended||!r.options.containsKey("overflow_policy")||"REJECT".equals(r.options.get("overflow_policy")))),"PK는 COPY 규칙 필수");
            require(source.column(a).type.equals(target.column(b).type),"PK 타입/길이 변경 미지원");
            keys.add(new KeyPair(a,b));
        }
        require(keys.stream().map(KeyPair::source).toList().equals(source.pk) && keys.stream().map(KeyPair::target).toList().equals(target.pk),"복합 PK 순서/대응 불일치");
        Set<String> supported=Set.of("ROW_COUNT_EQUAL","PK_SET_EQUAL","SUM_EQUAL","ROW_COMPARE_BY_KEY","SCHEMA_CONTRACT_MATCH","REJECT_COUNT_ZERO","CODE_MAP_MATCH","TARGET_LENGTH_FIT");
        for(Object item:list(root,"validation")){
            var v=map(item);
            require(supported.contains(string(v,"check"))&&"BLOCK".equals(string(v,"severity")),"미지원 검증 규칙 또는 차단 정책 누락");
            if(v.containsKey("rules"))require(ids.containsAll(list(v,"rules")),"검증 규칙 참조 오류");
            if(v.containsKey("rule"))require(ids.contains(string(v,"rule")),"검증 규칙 참조 오류");
            if("SUM_EQUAL".equals(v.get("check"))) {
                String a=string(v,"source"),b=string(v,"target");
                require("0.00".equals(string(v,"tolerance"))||"0".equals(string(v,"tolerance")),"SUM 허용 오차 0만 지원");
                require(rules.stream().anyMatch(r->r.sources.equals(List.of(a))&&r.targets.equals(List.of(b))&&(r.op==Op.COPY||r.op==Op.CAST)&&r.nullPolicy!=NullPolicy.DEFAULT&&(!r.extended||!r.options.containsKey("rounding_mode")))&&source.column(a).type.kind==Kind.DECIMAL,"SUM 검증 대상 불일치");
            }
        }
        return new MappingSpec(id,title,track,source,target,List.copyOf(rules),List.copyOf(keys),Map.copyOf(params),format,Collections.unmodifiableMap(exclusions));
    }
    public void requireReady(){
        for(Rule r:rules) if(r.op==Op.PARAMETER) require(parameters.get(r.parameter).value!=null,"승인 전 파라미터 value 필요: "+r.parameter);
    }
    private static Table table(Map<String,Object> t){
        String profile=string(t,"profile"); require(profile.matches("[A-Z][A-Z0-9_]{0,63}"),"프로필 이름 오류");
        var columns=new ArrayList<Column>(); var seen=new HashSet<String>();
        for(Object item:list(t,"columns")){
            var c=map(item); String name=ident(string(c,"name"));
            require(seen.add(name)&&c.get("nullable") instanceof Boolean,"중복 컬럼 또는 nullable 오류");
            columns.add(new Column(name,Type.parse(string(c,"type"),optional(c,"length_unit")),(Boolean)c.get("nullable"),optional(c,"comment")));
        }
        require(!columns.isEmpty()&&columns.size()<=500,"컬럼 수 제한");
        List<String> pk=list(t,"primary_key").stream().map(v->{require(v instanceof String,"PK 형식 오류");return ident((String)v);}).toList();
        require(!pk.isEmpty()&&new HashSet<>(pk).size()==pk.size(),"PK 필수/중복 금지");
        for(String k:pk)require(columns.stream().anyMatch(c->c.name.equals(k)&&!c.nullable),"PK 컬럼 NOT NULL 필요");
        var indexes=new ArrayList<Index>();var indexNames=new HashSet<String>();
        for(Object item:list(t,"indexes")){
            var x=map(item);String n=ident(string(x,"name"));
            List<String> cols=list(x,"columns").stream().map(v->{require(v instanceof String,"인덱스 컬럼 형식");return ident((String)v);}).toList();
            require(indexNames.add(n)&&x.get("unique") instanceof Boolean&&!cols.isEmpty()&&seen.containsAll(cols),"인덱스 정의 오류");
            indexes.add(new Index(n,cols,(Boolean)x.get("unique")));
        }
        require(list(t,"foreign_keys").isEmpty(),"FK가 있는 테이블은 이 버전에서 실행 지원하지 않습니다");
        var checks=new ArrayList<Check>();var checkNames=new HashSet<String>();
        if(t.containsKey("checks"))for(Object item:list(t,"checks")){
            var x=map(item);String n=ident(string(x,"name")),exp=string(x,"expression");
            require(checkNames.add(n)&&exp.length()<=2000,"CHECK 정의 오류");
            checks.add(new Check(n,exp));
        }
        return new Table(profile,enumeration(Engine.class,string(t,"engine")),optional(t,"version"),ident(string(t,"schema")),ident(string(t,"table")),List.copyOf(columns),pk,List.copyOf(indexes),List.copyOf(checks));
    }
    public static String ident(String s){require(s!=null&&s.matches("[A-Z][A-Z0-9_]{0,127}"),"대문자 비인용 식별자만 지원");return s;}
    static void keysOnly(Map<String,Object> m,Set<String> allowed){require(allowed.containsAll(m.keySet()),"지원하지 않는 매핑 속성");}
    static <E extends Enum<E>> E enumeration(Class<E> c,String s){try{return Enum.valueOf(c,s);}catch(Exception e){throw fail("지원하지 않는 값: "+s);}}
    static String string(Map<String,Object> m,String k){String s=optional(m,k);require(s!=null&&!s.isBlank(),k+" 필수");return s;}
    static String optional(Map<String,Object> m,String k){Object x=m.get(k);require(x==null||x instanceof String,k+" 문자열 형식 필요");return (String)x;}
    static List<?> list(Map<String,Object> m,String k){Object v=m.get(k);require(v instanceof List<?>,k+" 목록 필요");return (List<?>)v;}
    static Map<String,Object> map(Object o){
        require(o instanceof Map<?,?>,"객체 형식 필요");Map<String,Object> r=new LinkedHashMap<>();
        for(var e:((Map<?,?>)o).entrySet()){require(e.getKey() instanceof String,"키는 문자열이어야 합니다");r.put((String)e.getKey(),e.getValue());}
        return r;
    }
    public static void require(boolean b,String m){if(!b)throw fail(m);}
    public static IllegalArgumentException fail(String m){return new IllegalArgumentException(m);}
}
