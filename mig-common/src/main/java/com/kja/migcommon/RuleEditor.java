package com.kja.migcommon;

import java.util.*;
import org.yaml.snakeyaml.*;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.representer.Representer;
import static com.kja.migcommon.MappingSpec.require;

/** Grid editing rewrites YAML, then validates the entire contract before persisting. Body is retained as notes. */
public final class RuleEditor {
    private RuleEditor(){}
    public record Edit(String target,String source,String operation,String nullPolicy,String codeLines,String parameter,String note){}
    static Yaml safeYaml(){
        LoaderOptions opts=new LoaderOptions();opts.setAllowDuplicateKeys(false);opts.setMaxAliasesForCollections(0);opts.setCodePointLimit(MappingSpec.MAX_MD);opts.setNestingDepthLimit(20);
        DumperOptions dump=new DumperOptions();dump.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        return new Yaml(new SafeConstructor(opts),new Representer(dump),dump,opts);
    }
    public static String mappingYaml(String markdown){
        MappingSpec.parse(markdown);
        String normalized=markdown.replace("\r\n","\n");int end=normalized.indexOf("\n---\n",4);
        Yaml yaml=safeYaml();Map<String,Object> root=MappingSpec.map(yaml.load(normalized.substring(4,end)));
        return yaml.dump(root.get("mapping"));
    }
    public static String replaceMapping(String markdown,String mapping){
        require(MappingSpec.parse(markdown).formatVersion().equals("1.1"),"고급 매핑은 format 1.1에서 지원");
        require(mapping!=null&&mapping.length()<=MappingSpec.MAX_MD,"매핑 크기 제한");
        String normalized=markdown.replace("\r\n","\n");int end=normalized.indexOf("\n---\n",4);
        Yaml yaml=safeYaml();Map<String,Object> root=MappingSpec.map(yaml.load(normalized.substring(4,end)));
        try{root.put("mapping",MappingSpec.map(yaml.load(mapping)));}catch(RuntimeException e){throw MappingSpec.fail("매핑 YAML 형식 오류 또는 중복 키");}
        String result="---\n"+yaml.dump(root)+"---\n"+normalized.substring(end+5);
        MappingSpec.parse(result);return result;
    }
    @SuppressWarnings("unchecked")
    public static String edit(String markdown,Edit edit){
        MappingSpec before=MappingSpec.parse(markdown);
        require(before.formatVersion().equals("1.0"),"format 1.1은 MD 원문 편집을 이용하세요");
        var target=before.target().column(edit.target());
        var op=MappingSpec.Op.valueOf(edit.operation());
        var policy=MappingSpec.NullPolicy.valueOf(edit.nullPolicy());
        require(edit.note()==null||edit.note().length()<=2000,"규칙 설명 길이 제한");
        String normalized=markdown.replace("\r\n","\n");
        int end=normalized.indexOf("\n---\n",4);
        LoaderOptions opts=new LoaderOptions();opts.setAllowDuplicateKeys(false);opts.setMaxAliasesForCollections(0);opts.setCodePointLimit(MappingSpec.MAX_MD);opts.setNestingDepthLimit(20);
        DumperOptions dump=new DumperOptions();dump.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);dump.setPrettyFlow(true);
        Yaml yaml=new Yaml(new SafeConstructor(opts),new Representer(dump),dump,opts);
        Map<String,Object> doc=yaml.load(normalized.substring(4,end));
        List<Map<String,Object>> rules=(List<Map<String,Object>>)((Map<String,Object>)doc.get("mapping")).get("rules");
        Map<String,Object> rule=rules.stream().filter(x->edit.target().equals(x.get("target"))).findFirst().orElseThrow();
        for(String k:List.of("values","parameter","target_type","overflow_policy","rounding_policy","unmapped_policy"))rule.remove(k);
        rule.put("source",op==MappingSpec.Op.PARAMETER?null:edit.source());
        rule.put("op",op.name());rule.put("null_policy",policy.name());rule.put("note",edit.note()==null?"":edit.note());
        switch(op){
            case CAST -> {rule.put("target_type",target.type().sql());rule.put("overflow_policy","REJECT");rule.put("rounding_policy","REJECT_IF_PRECISION_LOSS");}
            case CODE_MAP -> {
                Map<String,String> values=new LinkedHashMap<>();
                for(String line:Objects.requireNonNullElse(edit.codeLines(),"").split("\\R")){
                    if(line.isBlank())continue;
                    int i=line.indexOf('=');
                    require(i>0&&i<line.length()-1,"코드 매핑은 한 줄에 원본=대상 형식");
                    require(values.putIfAbsent(line.substring(0,i),line.substring(i+1))==null,"코드 매핑 중복");
                }
                rule.put("values",values);rule.put("unmapped_policy","REJECT");
            }
            case PARAMETER -> rule.put("parameter",edit.parameter());
            case COPY -> {}
            default -> throw MappingSpec.fail("format 1.0 미지원 규칙");
        }
        String result="---\n"+yaml.dump(doc)+"---\n"+normalized.substring(end+5);
        MappingSpec.parse(result);
        return result;
    }
}
