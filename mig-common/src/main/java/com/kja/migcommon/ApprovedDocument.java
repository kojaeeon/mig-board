package com.kja.migcommon;

import java.util.*;
import org.yaml.snakeyaml.Yaml;
import static com.kja.migcommon.MappingSpec.*;

/** Produces a human and machine-readable approved specification from a ledger revision.
 * This is a derived document, NOT an execution authorization or the original signed bytes.
 */
public final class ApprovedDocument {
    private ApprovedDocument(){}
    public static String render(ApprovalBundle.Approved approved){return render(approved,null,null);}
    public static String render(ApprovalBundle.Approved approved,Long sourceSnapshotId,String sourceTableSha256){
        ApprovalBundle.validate(approved);
        MappingSpec spec=MappingSpec.parse(approved.markdown());
        String normalized=approved.markdown().replace("\r\n","\n");
        int end=normalized.indexOf("\n---\n",4);
        Yaml yaml=RuleEditor.safeYaml();
        Map<String,Object> root=map(yaml.load(normalized.substring(4,end)));
        Map<String,Object> approval=new LinkedHashMap<>();
        approval.put("state","APPROVED");approval.put("document_id",approved.documentId());
        approval.put("approved_by",approved.approvedBy());approval.put("approved_at",approved.approvedAt());
        approval.put("original_md_sha256",approved.mdSha256());
        approval.put("export_kind","RESOLVED_SPECIFICATION_NOT_EXECUTION_BUNDLE");
        if(sourceSnapshotId!=null){require(sourceTableSha256!=null&&sourceTableSha256.matches("[0-9a-f]{64}"),"메타 해시 형식");approval.put("asis_catalog_snapshot",sourceSnapshotId);approval.put("asis_catalog_table_sha256",sourceTableSha256);}
        root.put("status","APPROVED");root.put("revision",approved.version());root.put("approval",approval);
        if(spec.formatVersion().equals("1.1")){
            Map<String,Object> mapping=map(root.get("mapping"));
            List<Object> explicit=new ArrayList<>(list(mapping,"rules"));
            Set<String> ids=new HashSet<>();
            for(Rule r:spec.rules())if(!r.automatic())ids.add(r.id());
            Map<String,String> renamed=new HashMap<>();
            // Explicit COPYs freeze exactly the rules the reviewer saw; do not query the real DB.
            for(Rule r:spec.rules())if(r.automatic()){
                String id="RESOLVED_"+r.id();
                while(!ids.add(id))id+="_";
                require(id.length()<=80,"자동 규칙 ID 충돌");
                renamed.put(r.id(),id);
                Map<String,Object> entry=new LinkedHashMap<>();
                entry.put("id",id);entry.put("source",r.source());entry.put("target",r.target());entry.put("op","COPY");
                entry.put("null_policy",r.nullPolicy().name());entry.put("note","승인 시 동일 정의 자동 매핑 확정");
                explicit.add(entry);
            }
            mapping.put("default","EXPLICIT");mapping.put("rules",explicit);
            root.put("mapping",mapping);
            // Preserve rule reference semantics for validations that referenced generated IDs.
            List<Object> validations=new ArrayList<>();
            for(Object raw:list(root,"validation")){
                Map<String,Object> v=map(raw);
                if(v.containsKey("rule")){
                    String id=string(v,"rule");v.put("rule",renamed.getOrDefault(id,id));
                }
                if(v.containsKey("rules"))v.put("rules",list(v,"rules").stream().map(x->renamed.getOrDefault((String)x,(String)x)).toList());
                validations.add(v);
            }
            root.put("validation",validations);
        }
        String body=ReviewDocument.render(spec,"승인 v"+approved.version(),approved.mdSha256());
        String result="---\n"+yaml.dump(root)+"---\n\n"
            +"> 승인 확정 명세서: 원본 승인 개정 "+approved.version()+"에서 자동 생성했습니다. 자동 매핑은 프론트메터의 명시 COPY로 펼쳤습니다. "
            +"위 SHA-256은 원본 승인 MD 해시이며 이 파생 MD의 서명이 아닙니다. 실제 실행에는 별도 서명 승인 번들(.json)이 필요합니다. "
            +"등록 크기 제한 이내에서 이 파일을 다시 등록해도 새 초안으로 시작합니다.\n\n"+body;
        // Refuse to publish an export that no longer passes the contract parser.
        MappingSpec.parseDerived(result).requireReady();
        return result;
    }
}
