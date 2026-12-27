package com.kja.migboard.web;

import com.kja.migboard.contract.CutoverService;
import com.kja.migcommon.MappingSpec;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/contracts/plans")
public class CutoverController {
    private final CutoverService service;
    public CutoverController(CutoverService service){this.service=service;}
    @GetMapping public String page(@RequestParam(required=false) String id,Authentication a,Model m)throws Exception{
        MappingController.require(a,"ADMIN");
        m.addAttribute("plans",service.list());m.addAttribute("approved",service.approved());m.addAttribute("username",a.getName());
        if(id!=null){
            var plan=service.plan(id);m.addAttribute("plan",plan);
            m.addAttribute("tables",plan.documents().stream().map(d->MappingSpec.parse(d.markdown()).target().qualified()).toList());
        }
        return "migration/cutovers";
    }
    @PostMapping public String create(@RequestParam String name,@RequestParam String members,Authentication a,RedirectAttributes attrs)throws Exception{
        MappingController.require(a,"ADMIN");
        try {var row=service.create(name,members,a.getName());return "redirect:/contracts/plans?id="+row.id();}
        catch(IllegalArgumentException e){attrs.addFlashAttribute("error",e.getMessage());return "redirect:/contracts/plans";}
    }
    @GetMapping("/{id}/bundle") public ResponseEntity<byte[]> bundle(@PathVariable String id,Authentication a)throws Exception{
        MappingController.require(a,"ADMIN");
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).header(HttpHeaders.CACHE_CONTROL,"no-store")
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"cutover-"+java.util.UUID.fromString(id)+".json\"").body(service.export(id));
    }
}
