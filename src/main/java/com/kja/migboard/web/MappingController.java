package com.kja.migboard.web;

import java.util.List;
import com.kja.migboard.mapping.*;
import com.kja.migboard.mapping.Mapping;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/mappings")
public class MappingController {
    private final MappingService service;
    public MappingController(MappingService service) {this.service=service;}
    @GetMapping public List<Mapping> list(){ return service.list(); }
    @GetMapping("/{id}/history") public List<MappingHistory> history(@PathVariable long id){ return service.history(id); }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public Mapping create(@Valid @RequestBody MappingInput input,Authentication auth) {
        require(auth,"BUSINESS"); return service.create(input,auth.getName());
    }
    @PutMapping("/{id}")
    public Mapping update(@PathVariable long id,@RequestParam @Min(1) int version,
                          @Valid @RequestBody MappingInput input,Authentication auth) {
        require(auth,"BUSINESS"); return service.edit(id,version,input,auth.getName());
    }
    public record Review(@Min(1) int version, @Size(max=1000) String note) {}
    @PostMapping("/{id}/submit")
    public Mapping submit(@PathVariable long id,@Valid @RequestBody Review body,Authentication auth) {
        require(auth,"BUSINESS"); return service.submit(id,body.version(),auth.getName());
    }
    @PostMapping("/{id}/approve")
    public Mapping approve(@PathVariable long id,@Valid @RequestBody Review body,Authentication auth) {
        require(auth,"DA"); return service.review(id,body.version(),auth.getName(),true,body.note());
    }
    @PostMapping("/{id}/return")
    public Mapping reject(@PathVariable long id,@Valid @RequestBody Review body,Authentication auth) {
        require(auth,"DA"); return service.review(id,body.version(),auth.getName(),false,body.note());
    }
    static void require(Authentication auth,String role) {
        if(auth.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("ROLE_"+role)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"해당 역할에는 권한이 없습니다.");
    }
}
