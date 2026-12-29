package com.kja.migcommon;

import java.util.*;
import java.util.regex.*;
import static com.kja.migcommon.MappingSpec.*;

/** REVIEW-only Tibero DDL derived from the typed target contract, not arbitrary MD body SQL.
 * Checks are deliberately parsed from a small predicate grammar rather than pasted verbatim.
 */
public final class TargetDdl {
    private TargetDdl(){}
    public static String render(MappingSpec spec){
        Table t=spec.target();require(t.engine()==Engine.TIBERO,"TO-BE Tibero DDL만 지원");
        List<String> definitions=new ArrayList<>();
        for(Column c:t.columns())definitions.add("  "+ident(c.name())+" "+c.type().sql()+(c.nullable()?"":" NOT NULL"));
        definitions.add("  PRIMARY KEY ("+String.join(", ",t.pk())+")");
        Set<String> constraints=new HashSet<>();
        for(Check c:t.checks()){
            require(constraints.add(c.name()),"CHECK 이름 중복");
            definitions.add("  CONSTRAINT "+ident(c.name())+" CHECK ("+new Predicate(c.expression(),t).parse()+")");
        }
        StringBuilder b=new StringBuilder("CREATE TABLE ").append(t.qualified()).append(" (\n").append(String.join(",\n",definitions)).append("\n);\n");
        for(Index i:t.indexes()){
            b.append("\nCREATE ").append(i.unique()?"UNIQUE ":"").append("INDEX ").append(t.schema()).append(".").append(ident(i.name()))
                .append(" ON ").append(t.qualified()).append(" (").append(String.join(", ",i.columns())).append(");\n");
        }
        for(Column c:t.columns())if(c.comment()!=null&&!c.comment().isBlank()){
            // Keep arbitrary logical names out of executable SQL, including client substitution characters.
            b.append("-- ").append(c.name()).append(" 논리명: ").append(c.comment().replaceAll("[\\r\\n\\p{Cntrl}\\p{Zl}\\p{Zp}]", " ").replace("&","＆")).append("\n");
        }
        return b.toString();
    }
    public static String approved(ApprovalBundle.Approved approval){
        ApprovalBundle.validate(approval);
        MappingSpec spec=MappingSpec.parse(approval.markdown());
        return "-- MIG BOARD: 승인된 TO-BE 명세로 생성한 검토용 DDL\n"
            +"-- 문서: "+approval.documentId()+" / v"+approval.version()+"\n"
            +"-- 원본 승인 MD SHA-256: "+approval.mdSha256()+"\n"
            +"-- 실행 전 DBA가 대상 버전, 스키마, 이름 충돌, 테이블스페이스, 권한 및 제약조건을 별도 확인하세요.\n"
            +"-- 자동 실행/삭제/기존 테이블 변경 없음.\n\n"+render(spec);
    }

    private static final Pattern TOKEN=Pattern.compile("\\s*(?:([A-Za-z][A-Za-z0-9_]*)|('(?:''|[^'\\r\\n])*')|([+-]?[0-9]+(?:\\.[0-9]+)?)|(<=|>=|<>|!=|=|<|>)|([(),]))");
    private record Tok(String kind,String value){}
    private static final class Predicate {
        final Table table;final List<Tok> tokens=new ArrayList<>();int at=0,depth=0;
        Predicate(String expr,Table table){
            this.table=table;
            require(expr!=null&&!expr.isBlank()&&expr.length()<=2000,"CHECK 표현식 제한");
            Matcher m=TOKEN.matcher(expr);int pos=0;
            while(pos<expr.length()){
                if(expr.substring(pos).isBlank())break;
                m.region(pos,expr.length());require(m.lookingAt(),"CHECK 미지원 문법 (리터럴 비교/IN/BETWEEN/IS NULL/AND/OR만 지원)");
                for(int k=1;k<=5;k++)if(m.group(k)!=null){
                    String value=m.group(k);
                    require(k!=2||value.chars().noneMatch(c->Character.isISOControl(c)||c=='&'),"CHECK 문자 리터럴 제어문자/치환기호 금지");
                    tokens.add(new Tok(switch(k){case 1->"WORD";case 2->"TEXT";case 3->"NUMBER";case 4->"OP";default->"PUNCT";},value));
                }
                pos=m.end();require(tokens.size()<=500,"CHECK 토큰 수 제한");
            }
        }
        String parse(){String s=or();require(at==tokens.size(),"CHECK 뒤에 미지원 문법 존재");return s;}
        String or(){String a=and();while(take("OR"))a=a+" OR "+and();return a;}
        String and(){String a=atom();while(take("AND"))a=a+" AND "+atom();return a;}
        String atom(){
            if(take("(")){require(++depth<=10,"CHECK 괄호 깊이 제한");String s=or();expect(")");depth--;return "("+s+")";}
            Tok name=next();require(name.kind().equals("WORD"),"CHECK 대상 컬럼 필요");
            Column col=table.column(ident(name.value()));
            if(take("IS")){boolean not=take("NOT");expect("NULL");return col.name()+" IS "+(not?"NOT ":"")+"NULL";}
            boolean not=take("NOT");
            if(take("IN")){
                expect("(");List<String> vals=new ArrayList<>();vals.add(literal(col));while(take(","))vals.add(literal(col));expect(")");
                return col.name()+(not?" NOT":"")+" IN ("+String.join(", ",vals)+")";
            }
            if(take("BETWEEN")){String a=literal(col);expect("AND");String b=literal(col);return col.name()+(not?" NOT":"")+" BETWEEN "+a+" AND "+b;}
            require(!not,"CHECK NOT은 IN/BETWEEN/IS NULL 전용");
            Tok op=next();require(op.kind().equals("OP"),"CHECK 비교 연산자 필요");
            return col.name()+" "+op.value()+" "+literal(col);
        }
        String literal(Column col){
            Tok tok=next();
            require(col.type().kind()==Kind.TEXT&&tok.kind().equals("TEXT")||col.type().kind()==Kind.DECIMAL&&tok.kind().equals("NUMBER"),"CHECK 비교 리터럴 타입 불일치");
            if(tok.kind().equals("TEXT")){
                String text=tok.value().substring(1,tok.value().length()-1).replace("''","'");
                col.type().normalize(text);
            }else{
                try{col.type().normalize(new java.math.BigDecimal(tok.value()));}catch(NumberFormatException e){throw fail("CHECK 숫자 형식 오류");}
            }
            return tok.value();
        }
        Tok next(){require(at<tokens.size(),"CHECK 표현식 미완성");return tokens.get(at++);}
        boolean take(String value){if(at<tokens.size()&&tokens.get(at).value().equalsIgnoreCase(value)){at++;return true;}return false;}
        void expect(String value){require(take(value),"CHECK 문법 "+value+" 필요");}
    }
}
