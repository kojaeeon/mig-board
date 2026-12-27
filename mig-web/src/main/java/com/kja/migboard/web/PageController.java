package com.kja.migboard.web;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PageController {
    @GetMapping({"/", "/mappings", "/etl/plans", "/etl/validation", "/etl/execution", "/etl/connections", "/admin/accounts"})
    public String index(Model model,Authentication auth,jakarta.servlet.http.HttpServletRequest request) {
        String path=request.getRequestURI();
        model.addAttribute("page",path.equals("/admin/accounts") ? "admin-accounts" : path.startsWith("/etl/") ? "etl-"+path.substring(5) : path.equals("/") ? "dashboard" : "mappings");
        model.addAttribute("username",auth.getName());
        model.addAttribute("ownerKey",auth.getPrincipal() instanceof com.kja.migboard.account.AccountPrincipal p ? p.ownerKey() : auth.getName());
        model.addAttribute("role",auth.getAuthorities().iterator().next().getAuthority().replace("ROLE_",""));
        return "migration/mapping";
    }
}
