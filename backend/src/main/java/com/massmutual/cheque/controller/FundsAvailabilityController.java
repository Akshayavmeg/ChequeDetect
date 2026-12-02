package com.massmutual.cheque.controller;

import com.massmutual.cheque.validation.FundsAvailabilityService;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Funds availability against the mock reference balance. Read-only; no decision is made. */
@RestController
@RequestMapping("/api/v1/cheques/{id}/funds-availability")
public class FundsAvailabilityController {

    private final FundsAvailabilityService service;

    public FundsAvailabilityController(FundsAvailabilityService service) { this.service = service; }

    @GetMapping
    @PreAuthorize("hasAnyRole('OPERATOR','REVIEWER','ADMIN')")
    public FundsAvailabilityService.Result get(@PathVariable UUID id) { return service.evaluate(id); }
}
