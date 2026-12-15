package com.example.spike.datadictionary.api;

import java.util.List;
import java.util.Map;

import com.example.spike.datadictionary.application.DataDictionaryService;
import com.example.spike.datadictionary.domain.DataDictionaryDefinition;
import com.example.spike.serviceregistry.api.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Data Dictionary management + value validation API. Identity headers stand in for OIDC. */
@RestController
@RequestMapping(ApiPaths.BASE)
public class DataDictionaryController {

    private final DataDictionaryService service;

    public DataDictionaryController(DataDictionaryService service) {
        this.service = service;
    }

    @GetMapping(ApiPaths.DEFINITIONS)
    public List<DataDictionaryDefinition> list(@RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        return service.list(tenant);
    }

    @GetMapping(ApiPaths.DEFINITION)
    public DataDictionaryDefinition get(@PathVariable String key,
                                        @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                        @RequestParam(required = false) Integer version) {
        return service.getRequired(tenant, key, version);
    }

    @PostMapping(ApiPaths.DEFINITIONS)
    public DataDictionaryDefinition deploy(@RequestBody DataDictionaryDefinition definition) {
        return service.deploy(definition);
    }

    @DeleteMapping(ApiPaths.DEFINITION)
    public ResponseEntity<Void> delete(@PathVariable String key,
                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        service.delete(tenant, key);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(ApiPaths.VALIDATE)
    public Map<String, Object> validate(@PathVariable String key, @PathVariable String typeName,
                                        @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                        @RequestBody JsonNode value) {
        List<String> errors = service.validateValue(tenant, key, typeName, value);
        return Map.of("valid", errors.isEmpty(), "errors", errors);
    }
}
