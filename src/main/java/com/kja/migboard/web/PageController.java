package com.kja.migboard.web;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PageController {
    @GetMapping("/")
    public String index(Model model,Authentication auth) {
        model.addAttribute("username",auth.getName());
        model.addAttribute("role",auth.getAuthorities().iterator().next().getAuthority().replace("ROLE_",""));
        return "migration/mapping";
    }
}
