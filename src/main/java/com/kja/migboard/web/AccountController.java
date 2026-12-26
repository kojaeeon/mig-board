package com.kja.migboard.web;

import com.kja.migboard.account.AccountService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/accounts")
public class AccountController {
    private final AccountService service;
    public AccountController(AccountService service) { this.service=service; }
    @GetMapping public Object list() { return service.list(); }
    @PostMapping public Object create(@Valid @RequestBody AccountService.Create input,Authentication auth) { return service.create(input,auth.getName()); }
    @PutMapping("/{id}") public Object update(@PathVariable long id,@Valid @RequestBody AccountService.Update input,Authentication auth) { return service.update(id,input,auth.getName()); }
    public record Delete(@Min(1) int version) {}
    @DeleteMapping("/{id}") public Object delete(@PathVariable long id,@Valid @RequestBody Delete input,Authentication auth) {
        service.delete(id,input.version(),auth.getName()); return java.util.Map.of("deleted",true);
    }
    @GetMapping("/{id}/history") public Object history(@PathVariable long id) { return service.history(id); }
}
