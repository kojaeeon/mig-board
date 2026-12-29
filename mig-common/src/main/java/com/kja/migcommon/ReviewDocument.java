package com.kja.migcommon;

import java.util.*;
import static com.kja.migcommon.MappingSpec.*;

/** Canonical human-readable view from front matter. Raw Markdown notes are never evaluated. */
public final class ReviewDocument {
    private ReviewDocument(){}
    private static String cell(Object value){
        if(value==null||value.toString().isEmpty())return "-";
        return value.toString().replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("|","\\|").replace("\n"," ").replace("\r"," ");
    }
    public static String render(MappingSpec spec,String revision,String sha){
        StringBuilder b=new StringBuilder("# ").append(cell(spec.title())).append("\n\n")
            .append("- 문서: ").append(cell(spec.id())).append(" / ").append(cell(revision)).append("\n- SHA-256: ").append(cell(sha))
            .append("\n- 트랙: ").append(spec.track()).append("\n\n> 프론트메터에서 자동 생성된 검토용 명세서. DDL/SQL 실행 권한을 부여하지 않습니다.\n");
        table(b,"AS-IS",spec.source());table(b,"TO-BE",spec.target());
        b.append("\n## 매핑 규칙\n\n| ID | 원본 | 대상 | 방식 | NULL | 값 / 파라미터 | 설명 |\n|---|---|---|---|---|---|---|\n");
        for(Rule r:spec.rules()){
            String detail=r.op()==Op.CODE_MAP?new TreeMap<>(r.values()).toString():r.op()==Op.PARAMETER?r.parameter():r.op()==Op.CAST?spec.target().column(r.target()).type().sql():"";
            append(b,r.id(),String.join(", ",r.sources()),String.join(", ",r.targets()),r.automatic()?"AUTO_COPY":r.op(),r.nullPolicy(),r.extended()?r.detail():detail,r.note());
        }
        Set<String> mapped=new HashSet<>();
        for(Rule r:spec.rules())mapped.addAll(r.sources());
        b.append("\n## 원본 제외 컬럼 (사유는 원본 MD 참조)\n");
        for(Column c:spec.source().columns())if(!mapped.contains(c.name()))b.append("- ").append(c.name()).append(": ").append(cell(spec.exclusions().get(c.name()))).append("\n");
        if(spec.parameters().isEmpty())b.append("\n## 실행 파라미터\n없음\n");
        else{
            b.append("\n## 실행 파라미터\n\n| 이름 | 타입 | 승인 값 |\n|---|---|---|\n");
            for(var e:new TreeMap<>(spec.parameters()).entrySet())append(b,e.getKey(),e.getValue().type().sql(),e.getValue().value());
        }
        b.append("\n## 실행 및 검증 정책\n- 전체 1:1, 원본 동결, 빈 대상, 오류 시 전환 차단\n- 실제 컬럼 타입/NULL/PK 및 지정 인덱스·CHECK 이름 확인\n- 키 집합·전체 건수·키별 값 전체 대사(숫자 합계 동치 포함)\n- 재시작 시 승인 해시/원본 투영값 고정, 기존행 일치 검사\n- FK·활성 대상 트리거·복잡한 변환 및 제약 조건 DDL은 별도 DBA 검토\n");
        return b.toString();
    }
    private static void table(StringBuilder b,String label,Table t){
        b.append("\n## ").append(label).append(" ").append(t.qualified()).append("\n\n- DB: ").append(t.engine()).append(" / ").append(cell(t.version())).append("\n")
            .append("- PK: ").append(String.join(", ",t.pk())).append("\n\n| 컬럼 | 타입 | NULL 허용 | PK | 논리명 |\n|---|---|---|---|---|\n");
        for(Column c:t.columns())append(b,c.name(),c.type().sql(),c.nullable()?"Y":"N",t.pk().contains(c.name())?"Y":"-",c.comment());
        b.append("\n- 인덱스\n");
        for(Index i:t.indexes())b.append("  - ").append(i.name()).append(" (").append(String.join(", ",i.columns())).append(")").append(i.unique()?" UNIQUE":"").append("\n");
        for(Check c:t.checks())b.append("- CHECK ").append(c.name()).append(": ").append(cell(c.expression())).append("\n");
    }
    private static void append(StringBuilder b,Object... cols){b.append("| ");for(Object o:cols)b.append(cell(o)).append(" | ");b.append("\n");}
}
