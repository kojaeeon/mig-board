package com.kja.migcommon;

import java.math.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.Pattern;
import static com.kja.migcommon.MappingSpec.*;

/** Front matter 1.1. All operations are closed, deterministic row-local functions.
 * Resolved AUTO_COPY rules depend only on the signed table contract, never live metadata.
 */
final class ExtendedRules {
    private ExtendedRules(){}
    private static final Set<String> BASE=Set.of("id","source","sources","target","targets","op","note","null_policy","default_value","default_values","overflow_policy","rounding_policy","rounding_mode");
    private static final Set<Op> NUM=EnumSet.of(Op.ADD,Op.SUBTRACT,Op.MULTIPLY,Op.DIVIDE,Op.ROUND);
    private static final Set<Op> NULL_AWARE=EnumSet.of(Op.COALESCE,Op.DEFAULT,Op.CASE);
    private static final Set<String> FORMATS=Set.of("uuuuMMdd","uuuu-MM-dd","uuuuMMddHHmmss","uuuu-MM-dd HH:mm:ss","uuuu-MM-dd'T'HH:mm:ss");
    record Condition(String source,String operator,Object value){}
    record Branch(List<Condition> when,Object value){}

    static List<Rule> parse(Map<String,Object> mapping,Table source,Table target,Map<String,Parameter> params){
        String mode=Objects.requireNonNullElse(optional(mapping,"default"),"EXPLICIT");
        require(Set.of("EXPLICIT","AUTO_COPY").contains(mode),"mapping.default: EXPLICIT 또는 AUTO_COPY");
        Map<String,Map<String,String>> lookups=new LinkedHashMap<>();
        if(mapping.containsKey("lookups")) for(var e:map(mapping.get("lookups")).entrySet()){
            require(e.getKey().matches("[A-Za-z][A-Za-z0-9_-]{0,79}"),"LOOKUP 이름 오류");
            lookups.put(e.getKey(),textMap(e.getValue()));
        }
        List<Rule> result=new ArrayList<>();Set<String> used=new HashSet<>(),ids=new HashSet<>();
        for(Object item:list(mapping,"rules")){
            Map<String,Object> r=map(item);String id=string(r,"id");
            require(id.matches("[A-Za-z0-9_-]{1,80}")&&!id.startsWith("AUTO_")&&ids.add(id),"규칙 ID 오류/중복 (AUTO_는 예약)");
            Rule rule=parseRule(r,source,target,params,lookups,id);
            for(String dst:rule.targets())require(used.add(dst),"중복 대상 컬럼: "+dst);
            result.add(rule);
        }
        Set<String> excluded=new HashSet<>();
        for(Object item:list(mapping,"unmapped_source"))excluded.add(ident(string(map(item),"source")));
        if(mode.equals("AUTO_COPY"))for(int i=0;i<target.columns().size();i++){
            Column dst=target.columns().get(i);
            if(used.contains(dst.name())||excluded.contains(dst.name()))continue;
            Column src=source.columns().stream().filter(c->c.name().equals(dst.name())).findFirst().orElse(null);
            if(src!=null&&src.type().equals(dst.type())&&src.nullable()==dst.nullable()){
                result.add(new Rule("AUTO_"+(i+1),src.name(),dst.name(),Op.COPY,src.nullable()?NullPolicy.PRESERVE:NullPolicy.REJECT,Map.of(),null,"동일 이름·타입·NULL 정의",List.of(src.name()),List.of(dst.name()),Map.of(),true,true));
                used.add(dst.name());
            }
        }
        return List.copyOf(result);
    }

    private static Rule parseRule(Map<String,Object> r,Table source,Table target,Map<String,Parameter> params,Map<String,Map<String,String>> lookups,String id){
        Op op=enumeration(Op.class,string(r,"op"));
        NullPolicy np=enumeration(NullPolicy.class,Objects.requireNonNullElse(optional(r,"null_policy"),"REJECT"));
        List<String> src=names(r,"source","sources"),dst=names(r,"target","targets");
        require(src.size()<=500&&!dst.isEmpty()&&new HashSet<>(dst).size()==dst.size(),"대상 컬럼 필수/중복 금지");
        List<Column> sc=src.stream().map(source::column).toList(),dc=dst.stream().map(target::column).toList();
        require(op==Op.SPLIT?dst.size()>=2:dst.size()==1,"SPLIT만 다중 대상 지원");
        require(op==Op.CONSTANT||op==Op.PARAMETER?src.isEmpty():!src.isEmpty(),"원본 컬럼 수 오류");
        Set<String> allowed=new HashSet<>(BASE);
        Map<String,Object> o=new LinkedHashMap<>();
        Map<String,String> values=Map.of(); String param=null;
        Kind sk=sc.isEmpty()?null:sc.getFirst().type().kind(),dk=dc.getFirst().type().kind();
        switch(op){
            case COPY -> {arity(src,1);require(sk==dk,"COPY 타입 계열 불일치");}
            case CAST -> {arity(src,1);require(sk==Kind.DECIMAL&&dk==Kind.DECIMAL,"CAST는 NUMBER만 지원");allowed.add("target_type");if(r.containsKey("target_type"))require(Type.parse(string(r,"target_type"),null).equals(dc.getFirst().type()),"CAST 대상 타입 불일치");}
            case PARAMETER -> {allowed.add("parameter");param=string(r,"parameter");require(params.containsKey(param)&&params.get(param).type().equals(dc.getFirst().type()),"파라미터 타입 불일치");}
            case CONSTANT -> {allowed.add("value");o.put("value",literal(dc.getFirst().type(),r.get("value")));}
            case CONCAT -> {textCols(sc,dc);require(src.size()>=2,"CONCAT 입력 2개 이상");allowed.add("separator");String sep=Objects.requireNonNullElse(optional(r,"separator"),"");require(sep.length()<=4000,"구분자 길이 제한");o.put("separator",sep);}
            case SPLIT -> {
                arity(src,1);textCols(sc,dc);allowed.addAll(Set.of("separator","expected_parts","error_policy"));
                o.put("separator",nonempty(r,"separator"));int parts=integer(r,"expected_parts",dst.size(),2,500);
                require(parts==dst.size(),"분리 개수와 대상 컬럼 개수 불일치");o.put("expected_parts",parts);
                String error=Objects.requireNonNullElse(optional(r,"error_policy"),"REJECT");require(Set.of("REJECT","DEFAULT").contains(error),"분리 오류 정책");o.put("error_policy",error);
                if(error.equals("DEFAULT"))o.put("defaults",defaults(r,dc));
            }
            case SUBSTRING -> {arity(src,1);textCols(sc,dc);allowed.addAll(Set.of("start","length"));o.put("start",integer(r,"start",-1,1,4000));o.put("length",integer(r,"length",-1,1,4000));}
            case TRIM,UPPER,LOWER -> {arity(src,1);textCols(sc,dc);}
            case REPLACE -> {arity(src,1);textCols(sc,dc);allowed.addAll(Set.of("from","to"));o.put("from",nonempty(r,"from"));String replacement=optional(r,"to");require(replacement!=null&&replacement.length()<=4000,"REPLACE to 문자열 필수/길이 제한");o.put("to",replacement);}
            case LPAD,RPAD -> {arity(src,1);textCols(sc,dc);allowed.addAll(Set.of("length","pad"));o.put("length",integer(r,"length",-1,1,4000));String pad=nonempty(r,"pad");require(pad.codePointCount(0,pad.length())==1,"pad는 문자 1개만 가능");o.put("pad",pad);}
            case ADD,SUBTRACT,MULTIPLY,DIVIDE,ROUND -> {
                require(sc.stream().allMatch(c->c.type().kind()==Kind.DECIMAL)&&dk==Kind.DECIMAL,"산술 NUMBER 입력/출력 필수");
                allowed.add("operand");if(r.containsKey("operand"))o.put("operand",decimal(string(r,"operand")));
                if(op==Op.ROUND){arity(src,1);require(!r.containsKey("operand"),"ROUND operand 미사용");require(r.containsKey("rounding_mode"),"ROUND는 rounding_mode 필수");}
                else {int n=src.size()+(o.containsKey("operand")?1:0);require(n>=2&&n<=50,"산술 입력 2~50개");if(op==Op.DIVIDE)require(n==2,"DIVIDE 입력 2개 제한");}
            }
            case DATE_PARSE -> {arity(src,1);require(sk==Kind.TEXT&&isDate(dk),"DATE_PARSE 타입 오류");format(r,o,allowed);}
            case DATE_FORMAT -> {arity(src,1);require(isDate(sk)&&dk==Kind.TEXT,"DATE_FORMAT 타입 오류");format(r,o,allowed);}
            case DATE_ADD -> {arity(src,1);require(isDate(sk)&&isDate(dk),"DATE_ADD 타입 오류");allowed.add("days");o.put("days",integer(r,"days",Integer.MIN_VALUE,-365000,365000));}
            case CODE_MAP,LOOKUP -> {
                arity(src,1);textCols(sc,dc);
                if(op==Op.CODE_MAP){allowed.add("values");values=textMap(r.get("values"));}
                else{allowed.add("lookup");String name=string(r,"lookup");require(lookups.containsKey(name),"정의되지 않은 LOOKUP");values=lookups.get(name);o.put("lookup",name);}
                for(var e:values.entrySet()){sc.getFirst().type().normalize(e.getKey());dc.getFirst().type().normalize(e.getValue());}
                o.put("values",values);
                allowed.addAll(Set.of("unmapped_policy","fallback_value"));
                String unmapped=Objects.requireNonNullElse(optional(r,"unmapped_policy"),"REJECT");
                require(Set.of("REJECT","DEFAULT").contains(unmapped),"코드 미정의 정책 오류");o.put("unmapped_policy",unmapped);
                if(unmapped.equals("DEFAULT"))o.put("fallback_value",literal(dc.getFirst().type(),r.get("fallback_value")));
                else require(!r.containsKey("fallback_value"),"fallback_value는 DEFAULT 정책 필요");
            }
            case COALESCE -> {require(src.size()>=2&&sc.stream().allMatch(c->c.type().kind()==dk),"COALESCE 동일 계열 입력 2개 이상");}
            case NULLIF,DEFAULT -> {
                arity(src,1);require(sk==dk,"NULLIF/DEFAULT 타입 계열 불일치");allowed.add("value");
                o.put("value",literal(op==Op.NULLIF?sc.getFirst().type():dc.getFirst().type(),r.get("value")));
            }
            case CASE -> {
                allowed.addAll(Set.of("cases","else_value"));List<Branch> branches=new ArrayList<>();Set<String> referenced=new HashSet<>();
                for(Object b:list(r,"cases")){
                    Map<String,Object> branch=map(b);keysOnly(branch,Set.of("when","value"));List<Condition> tests=new ArrayList<>();
                    for(Object c:list(branch,"when")){
                        Map<String,Object> cond=map(c);keysOnly(cond,Set.of("source","operator","value"));
                        String n=ident(string(cond,"source")),operator=string(cond,"operator");
                        require(src.contains(n)&&Set.of("EQ","NE","GT","GE","LT","LE","IS_NULL","IS_NOT_NULL").contains(operator),"CASE 조건 또는 입력 오류");
                        referenced.add(n);boolean unary=operator.startsWith("IS_");
                        require(unary?!cond.containsKey("value"):cond.containsKey("value"),"CASE 비교값 오류");
                        tests.add(new Condition(n,operator,unary?null:literal(source.column(n).type(),cond.get("value"))));
                    }
                    require(!tests.isEmpty()&&tests.size()<=20,"CASE 조건 개수 제한");
                    branches.add(new Branch(List.copyOf(tests),literal(dc.getFirst().type(),branch.get("value"))));
                }
                require(!branches.isEmpty()&&branches.size()<=100&&referenced.containsAll(src),"CASE 분기/입력 누락 또는 개수 제한");
                o.put("cases",List.copyOf(branches));o.put("else_value",literal(dc.getFirst().type(),r.get("else_value")));
            }
        }
        keysOnly(r,allowed);
        String overflow=Objects.requireNonNullElse(optional(r,"overflow_policy"),"REJECT");
        require(Set.of("REJECT","TRUNCATE").contains(overflow),"길이 정책 오류");
        if(overflow.equals("TRUNCATE"))require(dc.stream().allMatch(c->c.type().kind()==Kind.TEXT&&"CHAR".equals(c.type().unit())),"명시적 절삭은 CHAR 문자형만 지원, BYTE는 오류");
        if(r.containsKey("overflow_policy"))o.put("overflow_policy",overflow);
        if(r.containsKey("rounding_policy"))require("REJECT_IF_PRECISION_LOSS".equals(string(r,"rounding_policy")),"rounding_policy는 REJECT_IF_PRECISION_LOSS만, 반올림은 rounding_mode로 명시");
        if(r.containsKey("rounding_mode")){
            require((NUM.contains(op)||op==Op.CAST)&&dk==Kind.DECIMAL&&!r.containsKey("rounding_policy"),"rounding_mode는 숫자 연산/CAST 전용");
            RoundingMode rounding=enumeration(RoundingMode.class,string(r,"rounding_mode"));require(rounding!=RoundingMode.UNNECESSARY,"반올림 방식 지정 필요");o.put("rounding_mode",rounding);
        }
        if(np==NullPolicy.DEFAULT)o.put("defaults",defaults(r,dc));
        if(r.containsKey("default_value")||r.containsKey("default_values"))require(np==NullPolicy.DEFAULT||"DEFAULT".equals(o.get("error_policy")),"기본값은 DEFAULT 정책 필요");
        if(np==NullPolicy.PRESERVE&&op!=Op.DEFAULT&&op!=Op.CASE&&op!=Op.CONSTANT&&op!=Op.PARAMETER)require(dc.stream().allMatch(Column::nullable),"NOT NULL 대상에 PRESERVE 금지");
        if(op==Op.NULLIF)require((dc.getFirst().nullable()&&np==NullPolicy.PRESERVE)||np==NullPolicy.DEFAULT,"NULLIF는 PRESERVE 또는 DEFAULT 필요");
        return new Rule(id,src.isEmpty()?null:src.getFirst(),dst.getFirst(),op,np,values,param,optional(r,"note"),src,dst,Collections.unmodifiableMap(o),false,true);
    }

    static Map<String,Object> apply(Rule r,Map<String,Object> row,MappingSpec spec){
        var o=r.options();List<Object> v=new ArrayList<>();
        for(String s:r.sources()){require(row.containsKey(s),"원본 값 누락 ("+r.id()+")");v.add(row.get(s));}
        List<Object> out;
        if(v.stream().anyMatch(Objects::isNull)&&!NULL_AWARE.contains(r.op()))out=nullResult(r);
        else {
            try {
                Object x=v.isEmpty()?null:v.getFirst();
                out=switch(r.op()){
                    case COPY,CAST -> one(x);
                    case PARAMETER -> one(spec.parameters().get(r.parameter()).value());
                    case CONSTANT -> one(o.get("value"));
                    case CONCAT -> {
                        String sep=(String)o.get("separator");
                        long length=(long)sep.length()*(v.size()-1)+v.stream().map(String.class::cast).mapToLong(String::length).sum();
                        require(length<=32000,"CONCAT 결과 길이 한도");
                        yield one(String.join(sep,v.stream().map(String.class::cast).toList()));
                    }
                    case SPLIT -> {
                        List<Object> parts=new ArrayList<>(Arrays.asList(((String)x).split(Pattern.quote((String)o.get("separator")),-1)));
                        if(parts.size()!=r.targets().size()||parts.contains("")){
                            require("DEFAULT".equals(o.get("error_policy")),"분리 형식 오류 ("+r.id()+")");yield defaultList(r);
                        }
                        yield parts;
                    }
                    case SUBSTRING -> {
                        String s=(String)x;int start=(int)o.get("start")-1,len=(int)o.get("length"),n=s.codePointCount(0,s.length());
                        require(start+len<=n,"SUBSTRING 범위 오류 ("+r.id()+")");yield one(s.substring(s.offsetByCodePoints(0,start),s.offsetByCodePoints(0,start+len)));
                    }
                    case TRIM -> one(((String)x).strip());
                    case REPLACE -> {
                        String s=(String)x,from=(String)o.get("from"),to=(String)o.get("to");long occurrences=0;
                        for(int p=s.indexOf(from);p>=0;p=s.indexOf(from,p+from.length()))occurrences++;
                        require(s.length()+occurrences*(to.length()-from.length())<=32000,"REPLACE 결과 길이 한도");
                        yield one(s.replace(from,to));
                    }
                    case LPAD,RPAD -> {
                        String s=(String)x;int n=(int)o.get("length")-s.codePointCount(0,s.length());require(n>=0,"PAD 길이 초과 ("+r.id()+")");
                        String pad=((String)o.get("pad")).repeat(n);yield one(r.op()==Op.LPAD?pad+s:s+pad);
                    }
                    case UPPER -> one(((String)x).toUpperCase(Locale.ROOT));
                    case LOWER -> one(((String)x).toLowerCase(Locale.ROOT));
                    case ADD,SUBTRACT,MULTIPLY,DIVIDE,ROUND -> {
                        BigDecimal n=(BigDecimal)x;List<Object> operands=new ArrayList<>(v.subList(1,v.size()));if(o.containsKey("operand"))operands.add(o.get("operand"));
                        for(Object operand:operands){BigDecimal b=(BigDecimal)operand;n=switch(r.op()){
                            case ADD -> n.add(b);case SUBTRACT -> n.subtract(b);case MULTIPLY -> n.multiply(b);
                            case DIVIDE -> {require(b.signum()!=0,"0으로 나눌 수 없음 ("+r.id()+")");yield o.containsKey("rounding_mode")?n.divide(b,spec.target().column(r.target()).type().scale(),(RoundingMode)o.get("rounding_mode")):n.divide(b);}
                            default -> throw fail("산술 규칙 오류");
                        };require(n.precision()<=1000&&Math.abs((long)n.scale())<=1000,"산술 중간값 한도");}
                        yield one(n);
                    }
                    case DATE_PARSE -> {
                        DateTimeFormatter f=formatter((String)o.get("format"));String pattern=(String)o.get("format");
                        yield one(pattern.contains("HH")?LocalDateTime.parse((String)x,f):LocalDate.parse((String)x,f).atStartOfDay());
                    }
                    case DATE_FORMAT -> one(formatter((String)o.get("format")).format((LocalDateTime)x));
                    case DATE_ADD -> one(((LocalDateTime)x).plusDays((int)o.get("days")));
                    case CODE_MAP,LOOKUP -> {
                        if(r.values().containsKey(x))yield one(r.values().get(x));
                        require("DEFAULT".equals(o.get("unmapped_policy")),"정의되지 않은 코드 ("+r.id()+")");yield one(o.get("fallback_value"));
                    }
                    case COALESCE -> one(v.stream().filter(Objects::nonNull).findFirst().orElse(null));
                    case NULLIF -> one(compare(x,o.get("value"))==0?null:x);
                    case DEFAULT -> one(x==null?o.get("value"):x);
                    case CASE -> {
                        Object result=o.get("else_value");
                        for(Object branch:(List<?>)o.get("cases")){
                            Branch b=(Branch)branch;
                            if(b.when().stream().allMatch(c->test(c,row))){result=b.value();break;}
                        }
                        yield one(result);
                    }
                };
            }catch(ArithmeticException|DateTimeException e){throw fail("변환 오류 ("+r.id()+")");}
        }
        // Empty strings are not silently converted to Oracle NULL. A rule must explicitly handle NULL.
        require(out.size()==r.targets().size(),"변환 결과 수 오류");
        Map<String,Object> result=new LinkedHashMap<>();
        for(int i=0;i<out.size();i++){
            Column col=spec.target().column(r.targets().get(i));Object x=out.get(i);
            if(x==null){
                if(r.nullPolicy()==NullPolicy.DEFAULT)x=defaultList(r).get(i);
                else require(r.nullPolicy()==NullPolicy.PRESERVE,"필수값 NULL ("+r.id()+")");
            }
            if(x instanceof String str&&"TRUNCATE".equals(o.get("overflow_policy"))&&str.codePointCount(0,str.length())>col.type().size())x=str.substring(0,str.offsetByCodePoints(0,col.type().size()));
            if(x instanceof BigDecimal n&&o.containsKey("rounding_mode"))x=n.setScale(col.type().scale(),(RoundingMode)o.get("rounding_mode"));
            require(x!=null||col.nullable(),"대상 필수값 NULL ("+r.id()+")");
            result.put(col.name(),col.type().normalize(x));
        }
        return result;
    }
    private static List<Object> nullResult(Rule r){return switch(r.nullPolicy()){
        case REJECT -> throw fail("필수값 NULL ("+r.id()+")");
        case PRESERVE -> Collections.nCopies(r.targets().size(),null);
        case DEFAULT -> defaultList(r);
    };}
    @SuppressWarnings("unchecked") private static List<Object> defaultList(Rule r){return (List<Object>)r.options().get("defaults");}
    private static List<Object> one(Object v){return Collections.singletonList(v);}
    private static boolean test(Condition c,Map<String,Object> row){
        Object x=row.get(c.source());if(c.operator().equals("IS_NULL"))return x==null;if(c.operator().equals("IS_NOT_NULL"))return x!=null;if(x==null)return false;
        int d=compare(x,c.value());return switch(c.operator()){case "EQ"->d==0;case "NE"->d!=0;case "GT"->d>0;case "GE"->d>=0;case "LT"->d<0;case "LE"->d<=0;default->throw fail("CASE 조건 오류");};
    }
    @SuppressWarnings({"rawtypes","unchecked"}) private static int compare(Object a,Object b){return ((Comparable)a).compareTo(b);}
    private static List<Object> defaults(Map<String,Object> r,List<Column> dc){
        require(r.containsKey("default_value")!=r.containsKey("default_values"),"기본값 하나 또는 기본값 목록 필요");
        List<?> items=r.containsKey("default_values")?list(r,"default_values"):Collections.singletonList(r.get("default_value"));
        require(items.size()==dc.size(),"기본값 개수 불일치");List<Object> out=new ArrayList<>();
        for(int i=0;i<items.size();i++)out.add(literal(dc.get(i).type(),items.get(i)));return List.copyOf(out);
    }
    private static List<String> names(Map<String,Object> r,String singular,String plural){
        require(!(r.containsKey(singular)&&r.containsKey(plural)),"단일/다중 컬럼 중복 선언");
        if(r.containsKey(plural))return list(r,plural).stream().map(x->{require(x instanceof String,"컬럼 이름 형식");return ident((String)x);}).toList();
        String s=optional(r,singular);return s==null?List.of():List.of(ident(s));
    }
    private static String nonempty(Map<String,Object> r,String key){String v=optional(r,key);require(v!=null&&!v.isEmpty()&&v.length()<=4000,key+" 문자열 필수/길이 제한");return v;}
    private static void arity(List<String> src,int n){require(src.size()==n,"원본 입력 개수 오류");}
    private static void textCols(List<Column> a,List<Column> b){require(a.stream().allMatch(c->c.type().kind()==Kind.TEXT)&&b.stream().allMatch(c->c.type().kind()==Kind.TEXT),"문자형 컬럼 필수");}
    private static boolean isDate(Kind k){return k==Kind.DATE||k==Kind.TIMESTAMP;}
    private static void format(Map<String,Object> r,Map<String,Object> o,Set<String> allowed){allowed.add("format");String f=string(r,"format");require(FORMATS.contains(f),"지원 날짜 형식만 허용");o.put("format",f);}
    private static DateTimeFormatter formatter(String f){return DateTimeFormatter.ofPattern(f,Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);}
    private static int integer(Map<String,Object> r,String k,int def,int min,int max){Object v=r.getOrDefault(k,def);require(v instanceof Integer&&(int)v>=min&&(int)v<=max,k+" 정수 범위 오류");return (int)v;}
    private static BigDecimal decimal(String v){
        require(v.length()<=80&&v.matches("[+-]?[0-9]+(\\.[0-9]+)?"),"숫자 리터럴 따옴표 형식 오류");
        return new BigDecimal(v);
    }
    private static Object literal(Type type,Object raw){
        require(raw instanceof String,"리터럴 값은 따옴표 문자열 필요");
        String v=(String)raw;
        try{return type.normalize(switch(type.kind()){
            case TEXT -> v;case DECIMAL -> decimal(v);case DATE,TIMESTAMP -> LocalDateTime.parse(v.replace(' ','T'));
        });}catch(DateTimeException|ArithmeticException e){throw fail("리터럴 형식 오류");}
    }
    private static Map<String,String> textMap(Object raw){
        Map<String,String> values=new LinkedHashMap<>();
        for(var e:map(raw).entrySet()){require(e.getValue() instanceof String&&!e.getKey().isEmpty(),"코드 매핑 문자열 필요");values.put(e.getKey(),(String)e.getValue());}
        require(!values.isEmpty()&&values.size()<=5000,"코드 매핑 개수 제한");
        return Collections.unmodifiableMap(values);
    }
}
