package com.example.spike.search.http;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.search.api.ApiPaths;
import com.example.spike.search.application.VariableExtractorDefinitionService;
import com.example.spike.search.application.VariableExtractorDefinitionService.ExtractorModel;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Variable-extractor model authoring (B2): Design read gate for
 * reads, Design write gate for deploy/delete/preview, same as the
 * legacy extractor endpoints. Model views carry the documented
 * content verbatim under {@code content} plus flattened fields.
 */
@RestController
public class VariableExtractorModelController {

    private final VariableExtractorDefinitionService definitions;
    private final EngineAccess designAccess;

    public VariableExtractorModelController(
            VariableExtractorDefinitionService definitions,
            EngineAccess designAccess) {
        this.definitions = definitions;
        this.designAccess = designAccess;
    }

    @GetMapping(ApiPaths.EXTRACTOR_MODELS)
    public Map<String, Object> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return Map.of("items",
                definitions.listModels(designRead(user, tenant, groups))
                        .stream()
                        .map(VariableExtractorModelController::view)
                        .toList());
    }

    @GetMapping(ApiPaths.EXTRACTOR_MODEL)
    public Map<String, Object> get(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return view(definitions.getModel(
                designRead(user, tenant, groups), key));
    }

    @PutMapping(ApiPaths.EXTRACTOR_MODEL)
    public Map<String, Object> deploy(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return view(definitions.deployModel(
                designWrite(user, tenant, groups), key, body));
    }

    /** Deploy with the key taken from the body. */
    @PutMapping(ApiPaths.EXTRACTOR_MODELS)
    public Map<String, Object> deployFromBody(
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return view(definitions.deployModel(
                designWrite(user, tenant, groups), null, body));
    }

    @DeleteMapping(ApiPaths.EXTRACTOR_MODEL)
    public ResponseEntity<Void> delete(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        definitions.deleteModel(designWrite(user, tenant, groups), key);
        return ResponseEntity.noContent().build();
    }

    /**
     * Preview a draft ({@code {definition, variables}}) or the
     * stored model ({@code {variables}}); no index write.
     */
    @PostMapping(ApiPaths.EXTRACTOR_MODEL_PREVIEW)
    public Map<String, Object> preview(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return definitions.preview(designWrite(user, tenant, groups),
                key, body);
    }

    private static Map<String, Object> view(ExtractorModel model) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", model.id());
        view.put("key", model.key());
        view.put("name", model.name());
        view.put("version", model.version());
        view.put("content", model.content());
        view.put("updatedAt", String.valueOf(model.updatedAt()));
        return view;
    }

    private String designRead(String user, String tenant,
                              String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireRead(identity);
        return identity.effectiveTenant();
    }

    private String designWrite(String user, String tenant,
                               String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireWrite(identity);
        return identity.effectiveTenant();
    }
}
