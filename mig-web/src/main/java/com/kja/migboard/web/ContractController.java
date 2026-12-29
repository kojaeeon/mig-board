package com.kja.migboard.web;

import com.kja.migboard.contract.*;
import com.kja.migcommon.MappingSpec;
import java.nio.charset.StandardCharsets;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.server.ResponseStatusException;

@Controller
@RequestMapping("/contracts")
public class ContractController {
    private final ContractService service;
    public ContractController(ContractService service){this.service=service;}
    private static boolean admin(Authentication a){return a.getAuthorities().stream().anyMatch(x->x.getAuthority().equals("ROLE_ADMIN"));}
    @GetMapping public String page(@RequestParam(required=false) String id,@RequestParam(required=false) Integer version,Authentication a,Model m){
        String owner=MappingController.ownerKey(a);boolean admin=admin(a);
        m.addAttribute("documents",service.list(owner,admin));m.addAttribute("admin",admin);m.addAttribute("username",a.getName());
        if(id!=null){
            var latest=service.current(id,owner,admin);
            var selected=version==null?latest:service.revision(id,version,owner,admin);
            m.addAttribute("doc",selected);m.addAttribute("current",latest.version()==selected.version());
            m.addAttribute("own",selected.owner().equals(owner));var spec=MappingSpec.parse(selected.markdown());m.addAttribute("spec",spec);m.addAttribute("tables",java.util.List.of(spec.source(),spec.target()));
            var codes=new java.util.HashMap<String,String>();
            for(var rule:spec.rules())codes.put(rule.target(),new java.util.TreeMap<>(rule.values()).entrySet().stream()
                .map(e->e.getKey()+"="+e.getValue()).collect(java.util.stream.Collectors.joining("\n")));
            m.addAttribute("codeTexts",codes);
            m.addAttribute("autoCount",spec.rules().stream().filter(MappingSpec.Rule::automatic).count());
            if(spec.formatVersion().equals("1.1"))m.addAttribute("mappingYaml",com.kja.migcommon.RuleEditor.mappingYaml(selected.markdown()));
            m.addAttribute("history",service.history(id,owner,admin));
            var pin=service.catalogPin(id,selected.version(),owner,admin);m.addAttribute("catalogPin",pin);
            m.addAttribute("catalogLatest",service.catalogPinnedToLatest(spec,pin));
            if(admin)m.addAttribute("evidence",service.evidence(id,selected.version(),owner,true));
        }
        return "migration/contracts";
    }
    @PostMapping public String create(@RequestParam(required=false) String markdown,@RequestParam(required=false) MultipartFile file,Authentication a,RedirectAttributes r){
        MappingController.require(a,"BUSINESS");
        try {
            if(file!=null&&!file.isEmpty()){
                if(file.getSize()>MappingSpec.MAX_MD*4L)throw new IllegalArgumentException("MD 크기 제한");
                markdown=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(file.getBytes())).toString();
            }
            var doc=service.create(markdown,MappingController.ownerKey(a),a.getName());
            return "redirect:/contracts?id="+doc.documentId();
        } catch(IllegalArgumentException e){r.addFlashAttribute("error",e.getMessage());}
          catch(java.io.IOException e){r.addFlashAttribute("error","UTF-8 MD 파일을 확인하세요.");}
        return "redirect:/contracts";
    }
    @PostMapping("/{id}/transition") public String transition(@PathVariable String id,@RequestParam int version,@RequestParam String action,
        @RequestParam(required=false) String markdown,@RequestParam(required=false) String note,Authentication a,RedirectAttributes r){
        try {service.transition(id,version,action,markdown,note,MappingController.ownerKey(a),a.getName(),admin(a));}
        catch(IllegalArgumentException e){r.addFlashAttribute("error",e.getMessage());}
        catch(ResponseStatusException e){if(e.getStatusCode()==HttpStatus.FORBIDDEN||e.getStatusCode()==HttpStatus.NOT_FOUND)throw e;r.addFlashAttribute("error",e.getReason());}
        return "redirect:/contracts?id="+java.util.UUID.fromString(id);
    }
    @PostMapping("/{id}/rule") public String rule(@PathVariable String id,@RequestParam int version,
        @RequestParam String target,@RequestParam(required=false) String source,@RequestParam String operation,
        @RequestParam String nullPolicy,@RequestParam(required=false) String codeLines,@RequestParam(required=false) String parameter,
        @RequestParam(required=false) String note,Authentication a,RedirectAttributes r){
        try{
            service.editRule(id,version,new com.kja.migcommon.RuleEditor.Edit(target,source,operation,nullPolicy,codeLines,parameter,note),
                MappingController.ownerKey(a),a.getName(),admin(a));
        }catch(IllegalArgumentException e){r.addFlashAttribute("error",e.getMessage());}
         catch(ResponseStatusException e){if(e.getStatusCode()==HttpStatus.FORBIDDEN||e.getStatusCode()==HttpStatus.NOT_FOUND)throw e;r.addFlashAttribute("error",e.getReason());}
        return "redirect:/contracts?id="+java.util.UUID.fromString(id);
    }
    @PostMapping("/{id}/mapping") public String mapping(@PathVariable String id,@RequestParam int version,@RequestParam String mapping,Authentication a,RedirectAttributes r){
        try{service.editMapping(id,version,mapping,MappingController.ownerKey(a),a.getName(),admin(a));}
        catch(IllegalArgumentException e){r.addFlashAttribute("error",e.getMessage());}
        catch(ResponseStatusException e){if(e.getStatusCode()==HttpStatus.FORBIDDEN||e.getStatusCode()==HttpStatus.NOT_FOUND)throw e;r.addFlashAttribute("error",e.getReason());}
        return "redirect:/contracts?id="+java.util.UUID.fromString(id);
    }
    @PostMapping("/evidence") public String evidence(@RequestParam MultipartFile file,@RequestParam String id,@RequestParam int version,Authentication a,RedirectAttributes r){
        MappingController.require(a,"ADMIN");
        try{
            service.current(java.util.UUID.fromString(id).toString(),MappingController.ownerKey(a),true);
            if(file.getSize()>=50_000)throw new IllegalArgumentException("증적 크기 제한");
            service.importEvidence(file.getBytes(),id,version,a.getName(),true);
            r.addFlashAttribute("notice","서명된 배치 증적 등록 완료");
        }catch(ResponseStatusException e){r.addFlashAttribute("error",e.getReason());}
         catch(Exception e){r.addFlashAttribute("error","증적 서명, 형식, 승인 개정본을 확인하세요.");}
        return "redirect:/contracts?id="+java.util.UUID.fromString(id)+"&version="+version;
    }
    @GetMapping("/{id}/versions/{version}/bundle") public ResponseEntity<byte[]> bundle(@PathVariable String id,@PathVariable int version,Authentication a)throws Exception{
        byte[] body=service.export(id,version,MappingController.ownerKey(a),admin(a));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).header(HttpHeaders.CACHE_CONTROL,"no-store")
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"mig-"+java.util.UUID.fromString(id)+"-v"+version+".json\"").body(body);
    }
    @GetMapping("/{id}/versions/{version}/review") public ResponseEntity<byte[]> review(@PathVariable String id,@PathVariable int version,Authentication a){
        var doc=service.revision(id,version,MappingController.ownerKey(a),admin(a));
        String review=com.kja.migcommon.ReviewDocument.render(MappingSpec.parse(doc.markdown()),"v"+version+" "+doc.status(),doc.sha256());
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/markdown;charset=UTF-8")).header(HttpHeaders.CACHE_CONTROL,"no-store")
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"mig-"+java.util.UUID.fromString(id)+"-v"+version+"-review.md\"").body(review.getBytes(StandardCharsets.UTF_8));
    }
    @GetMapping("/{id}/versions/{version}/target-ddl") public ResponseEntity<byte[]> targetDdl(@PathVariable String id,@PathVariable int version,Authentication a){
        byte[] body=service.exportTargetDdl(id,version,MappingController.ownerKey(a),admin(a)).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/plain;charset=UTF-8")).header(HttpHeaders.CACHE_CONTROL,"no-store")
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"mig-"+java.util.UUID.fromString(id)+"-v"+version+"-target.sql\"").body(body);
    }
    @GetMapping("/{id}/versions/{version}/approved-md") public ResponseEntity<byte[]> approvedMd(@PathVariable String id,@PathVariable int version,Authentication a){
        byte[] body=service.exportApprovedMd(id,version,MappingController.ownerKey(a),admin(a)).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/markdown;charset=UTF-8")).header(HttpHeaders.CACHE_CONTROL,"no-store")
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"mig-"+java.util.UUID.fromString(id)+"-v"+version+"-approved.md\"").body(body);
    }
    @GetMapping("/{id}/versions/{version}/md") public ResponseEntity<byte[]> md(@PathVariable String id,@PathVariable int version,Authentication a){
        var doc=service.revision(id,version,MappingController.ownerKey(a),admin(a));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/markdown;charset=UTF-8")).header(HttpHeaders.CACHE_CONTROL,"no-store")
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"mig-"+java.util.UUID.fromString(id)+"-v"+version+".md\"").body(doc.markdown().getBytes(StandardCharsets.UTF_8));
    }
}
