package com.kja.migboard.web;

import com.kja.migboard.etl.EtlService;
import com.kja.migboard.etl.ConnectionProfiles;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/etl")
public class EtlController {
    private final EtlService service;
    public EtlController(EtlService service) { this.service=service; }
    @GetMapping("/connections") public Object connections() { return service.connections(); }
    @GetMapping("/connection-presets") public Object connectionPresets() { return ConnectionProfiles.presets(); }
    @PostMapping("/connections") public Object connection(@Valid @RequestBody EtlService.ConnectionInput input) { return service.connection(input); }
    @GetMapping("/plans") public Object plans() { return service.plans(); }
    @PostMapping("/plans") public Object plan(@Valid @RequestBody EtlService.PlanInput input,Authentication auth) { return service.plan(input,auth.getName()); }
    @DeleteMapping("/plans/{id}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void deletePlan(@PathVariable long id,Authentication auth) { service.deletePlan(id,auth.getName()); }
    @GetMapping("/sandbox-status") public Object sandboxStatus() { return service.sandboxStatus(); }
    @PostMapping("/oracle-demo") public Object oracleDemo() { return service.oracleDemo(); }
    @PostMapping("/demo") public Object demo() { return service.demo(); }
    @PostMapping("/plans/{id}/check") public Object check(@PathVariable long id) { return service.check(id); }
    @PostMapping("/plans/{id}/execute") public Object execute(@PathVariable long id) { return service.execute(id); }
    @PostMapping("/plans/{id}/validate") public Object validate(@PathVariable long id) { return service.validate(id); }
    @GetMapping("/plans/{id}/comparison") public Object comparison(@PathVariable long id) { return service.comparison(id); }
    @GetMapping("/runs") public Object runs() { return service.runs(); }
}
