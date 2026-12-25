package com.example.spike.design.http;

import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.design.api.DesignException;
import com.example.spike.design.api.TypedContractModels.ContractDefinition;
import com.example.spike.design.api.TypedContractModels.ContractImpact;
import com.example.spike.design.api.TypedContractModels.ContractPin;
import com.example.spike.design.api.TypedContractModels.ContractResolve;
import com.example.spike.design.api.TypedContractModels.ContractSaveResult;
import com.example.spike.design.api.TypedContractModels.ContractValidation;
import com.example.spike.design.api.TypedContractModels.ContractView;
import com.example.spike.design.api.TypedContractModels.PinRequest;
import com.example.spike.design.api.TypedContractModels.ValidateRequest;
import com.example.spike.design.application.TypedContractService;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.kernel.http.ApiHeaders;

/**
 * API typed contract dưới
 * {@code /api/modeling/definitions/{type}/{key}/contract}:
 * cùng cổng EngineAccess với editor (đọc: access-design/
 * access-modeling, ghi/pin: access-modeling-write). Tenant từ
 * danh tính; model/hợp đồng tenant khác 404.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class TypedContractController {

    private final TypedContractService service;
    private final EngineAccess accessControl;

    public TypedContractController(TypedContractService service,
                                   EngineAccess accessControl) {
        this.service = service;
        this.accessControl = accessControl;
    }

    @GetMapping(ApiPaths.CONTRACT)
    public ContractView get(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String type, @PathVariable String key) {
        EngineAccess.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        return service.get(identity.effectiveTenant(), type, key);
    }

    @PutMapping(ApiPaths.CONTRACT)
    public ContractSaveResult save(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String type, @PathVariable String key,
            @RequestBody(required = false)
            ContractDefinition definition) {
        EngineAccess.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return service.save(identity.effectiveTenant(),
                identity.effectiveUser(), type, key, definition);
    }

    @GetMapping(ApiPaths.CONTRACT_VERSIONS)
    public List<ContractView> versions(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String type, @PathVariable String key) {
        EngineAccess.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        return service.versions(identity.effectiveTenant(), type,
                key);
    }

    @PostMapping(ApiPaths.CONTRACT_VALIDATE)
    public ContractValidation validate(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String type, @PathVariable String key,
            @RequestBody(required = false) ValidateRequest body) {
        EngineAccess.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        return service.validate(identity.effectiveTenant(), type,
                key, body == null ? null : body.direction(),
                body == null ? null : body.values());
    }

    @PostMapping(ApiPaths.CONTRACT_PINS)
    public ContractPin pin(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String type, @PathVariable String key,
            @RequestBody(required = false) PinRequest body) {
        EngineAccess.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return service.pin(identity.effectiveTenant(),
                identity.effectiveUser(), type, key, body);
    }

    @GetMapping(ApiPaths.CONTRACT_PINS)
    public List<ContractPin> pins(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String type, @PathVariable String key) {
        EngineAccess.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        return service.pins(identity.effectiveTenant(), type, key);
    }

    @GetMapping(ApiPaths.CONTRACT_RESOLVE)
    public ContractResolve resolve(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String type, @PathVariable String key,
            @RequestParam(required = false) String mode,
            @RequestParam(required = false) Integer pinnedVersion) {
        EngineAccess.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        return service.resolve(identity.effectiveTenant(), type, key,
                mode, pinnedVersion);
    }

    @GetMapping(ApiPaths.CONTRACT_IMPACT)
    public ContractImpact impact(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String type, @PathVariable String key) {
        EngineAccess.Identity identity =
                accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        return service.impact(identity.effectiveTenant(), type, key);
    }

    @ExceptionHandler(DesignException.class)
    public ResponseEntity<Map<String, String>> handle(
            DesignException e) {
        return ResponseEntity.status(e.getStatus()).body(Map.of(
                "errorCode", e.getErrorCode(),
                "message", e.getMessage() == null ? ""
                        : e.getMessage()));
    }
}
