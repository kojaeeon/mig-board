package com.kja.migboard.web;

import com.kja.migboard.catalog.*;
import com.kja.migcommon.catalog.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Controller
@RequestMapping("/catalog")
public class CatalogController {
    private final CatalogService catalog;private final CatalogProfiles profiles;
    public CatalogController(CatalogService catalog,CatalogProfiles profiles){this.catalog=catalog;this.profiles=profiles;}
    private static boolean admin(Authentication a){return a.getAuthorities().stream().anyMatch(x->x.getAuthority().equals("ROLE_ADMIN"));}
    @GetMapping public String page(@RequestParam(required=false) Long snapshot,@RequestParam(required=false) String table,@RequestParam(required=false) String q,Authentication a,Model m){
        boolean admin=admin(a);m.addAttribute("admin",admin);m.addAttribute("username",a.getName());
        m.addAttribute("snapshots",catalog.list());m.addAttribute("allowLab",catalog.allowLab());
        if(admin)m.addAttribute("profiles",profiles.selections());
        if(snapshot!=null){
            try{
                var head=catalog.get(snapshot);m.addAttribute("head",head);m.addAttribute("tables",catalog.tables(snapshot,q));m.addAttribute("q",q);
                var latest=catalog.latest(head.profile(),head.schema());m.addAttribute("active",latest!=null&&latest.id()==snapshot);
                if(table!=null){var d=catalog.definition(snapshot,table);m.addAttribute("definition",d);}
            }catch(IllegalArgumentException e){m.addAttribute("error",e.getMessage());}
        }
        return "migration/catalog";
    }
    @PostMapping("/import") public String importFile(@RequestParam MultipartFile file,Authentication a,RedirectAttributes r){
        MappingController.require(a,"ADMIN");
        try{
            if(file.isEmpty()||file.getSize()>CatalogSnapshot.MAX_BYTES)throw new IllegalArgumentException("메타 JSON 파일 크기 제한");
            CatalogSnapshot s=CatalogSnapshot.parse(file.getBytes());long id=catalog.save(s,a.getName(),"IMPORT");
            r.addFlashAttribute("notice","메타 스냅샷 등록 완료: "+s.tables().size()+" 테이블");
            return "redirect:/catalog?snapshot="+id;
        }catch(IllegalArgumentException e){r.addFlashAttribute("error",e.getMessage());}
        catch(IOException e){r.addFlashAttribute("error","메타 JSON 파일 읽기 오류");}
        return "redirect:/catalog";
    }
    @PostMapping("/capture") public String capture(@RequestParam String profile,@RequestParam String schema,Authentication a,RedirectAttributes r){
        MappingController.require(a,"ADMIN");
        try{
            long id=catalog.save(profiles.capture(profile,schema),a.getName(),"JDBC");
            r.addFlashAttribute("notice","읽기 전용 DB 메타 수집 및 저장 완료");return "redirect:/catalog?snapshot="+id;
        }catch(IllegalArgumentException e){r.addFlashAttribute("error",e.getMessage());return "redirect:/catalog";}
    }
    @GetMapping("/{id}/json") public ResponseEntity<byte[]> download(@PathVariable long id,Authentication a){
        MappingController.require(a,"ADMIN");
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).header(HttpHeaders.CACHE_CONTROL,"no-store")
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"mig-catalog-"+id+".json\"").body(catalog.download(id));
    }
    @GetMapping("/{id}/table-md") public ResponseEntity<byte[]> definitionMd(@PathVariable long id,@RequestParam String table,Authentication a){
        var h=catalog.get(id);var d=catalog.definition(id,table);var t=d.table();
        StringBuilder b=new StringBuilder("# AS-IS 테이블 정의서\n\n- 프로필: ").append(cell(h.profile())).append("\n- DB: ").append(cell(h.engine())).append(" / ").append(cell(h.dbVersion()))
            .append("\n- 테이블: ").append(cell(h.schema())).append(".").append(cell(t.name())).append("\n- 스냅샷: ").append(id).append(" / ").append(cell(h.capturedAt())).append("\n- SHA-256: ").append(d.sha256()).append("\n- 주석: ").append(cell(t.comment()))
            .append("\n- PK: ").append(cell(t.primaryKey().toString())).append("\n\n|순번|컬럼|타입|NULL|PK|기본값|논리명|\n|---|---|---|---|---|---|---|\n");
        for(var c:t.columns())b.append("|").append(c.ordinal()).append("|").append(cell(c.name())).append("|").append(cell(c.declaredType())).append("|").append(c.nullable()?"Y":"N")
            .append("|").append(t.primaryKey().contains(c.name())?"Y":"").append("|").append(cell(c.defaultText())).append("|").append(cell(c.comment())).append("|\n");
        b.append("\n## 인덱스\n");for(var i:t.indexes())b.append("- ").append(cell(i.name())).append(" ").append(cell(i.columns().toString())).append(i.unique()?" UNIQUE":"").append("\n");
        b.append("\n## 제약조건\n");for(var c:t.constraints())b.append("- ").append(cell(c.name())).append(" / ").append(cell(c.kind())).append(" / ").append(cell(c.status())).append(" / ").append(cell(c.columns().toString())).append("\n");
        if(h.lab())b.append("\n> 합성 실습 메타입니다.\n");
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/markdown;charset=UTF-8")).header(HttpHeaders.CACHE_CONTROL,"no-store")
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"mig-catalog-"+id+"-table.md\"").body(b.toString().getBytes(StandardCharsets.UTF_8));
    }
    private static String cell(String s){return s==null?"-":s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("|","\\|").replace("\r"," ").replace("\n"," ");}
}
