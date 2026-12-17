package com.example.spike.identity.directory.scim;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * SCIM 2.0 provisioning endpoint. SECURITY INTEGRATION (integrator, not
 * done here by design): the security filter chain must permit these paths
 * so the provisioner bearer token (checked in ScimService) is the gate,
 * in both dev-header and oidc modes:
 *   /scim/v2/**  (Users, Groups, ServiceProviderConfig, Schemas, ResourceTypes)
 * Without that permit, oidc mode returns 401 before SCIM auth runs.
 */
@RestController
@RequestMapping("/scim/v2")
public class ScimController {
    public static final String SCIM_JSON = "application/scim+json";

    private final ScimService service;

    public ScimController(ScimService service) {
        this.service = service;
    }

    @GetMapping(value = "/ServiceProviderConfig", produces = SCIM_JSON)
    public Map<String, Object> serviceProviderConfig(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        service.authorize(auth);
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:ServiceProviderConfig"));
        config.put("patch", Map.of("supported", true));
        config.put("bulk", Map.of("supported", true,
                "maxOperations", service.maxBulkOperations(),
                "maxPayloadSize", 1048576));
        config.put("filter", Map.of("supported", true,
                "maxResults", service.maxPageSize()));
        config.put("changePassword", Map.of("supported", false));
        config.put("sort", Map.of("supported", true));
        config.put("etag", Map.of("supported", true));
        config.put("authenticationSchemes", List.of(Map.of(
                "type", "oauthbearertoken", "name", "Bearer provisioner token",
                "description", "Per-tenant provisioner token (secret://), hashed compare")));
        config.put("meta", Map.of("resourceType", "ServiceProviderConfig",
                "location", "/scim/v2/ServiceProviderConfig"));
        return config;
    }

    @GetMapping(value = "/ResourceTypes", produces = SCIM_JSON)
    public Map<String, Object> resourceTypes(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        service.authorize(auth);
        return listOf(List.of(
                resourceType("User", "/scim/v2/Users", ScimService.USER_SCHEMA),
                resourceType("Group", "/scim/v2/Groups", ScimService.GROUP_SCHEMA)));
    }

    @GetMapping(value = "/ResourceTypes/{name}", produces = SCIM_JSON)
    public Map<String, Object> resourceTypeByName(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable String name) {
        service.authorize(auth);
        if ("User".equalsIgnoreCase(name)) {
            return resourceType("User", "/scim/v2/Users", ScimService.USER_SCHEMA);
        }
        if ("Group".equalsIgnoreCase(name)) {
            return resourceType("Group", "/scim/v2/Groups", ScimService.GROUP_SCHEMA);
        }
        throw new ScimService.ScimException(404, null, "ResourceType not found: " + name);
    }

    @GetMapping(value = "/Schemas", produces = SCIM_JSON)
    public Map<String, Object> schemas(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        service.authorize(auth);
        return listOf(List.of(userSchema(), groupSchema()));
    }

    @GetMapping(value = "/Schemas/{id:.+}", produces = SCIM_JSON)
    public Map<String, Object> schemaById(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable String id) {
        service.authorize(auth);
        if (ScimService.USER_SCHEMA.equals(id) || ScimService.ENTERPRISE_SCHEMA.equals(id)) {
            return userSchema();
        }
        if (ScimService.GROUP_SCHEMA.equals(id)) {
            return groupSchema();
        }
        throw new ScimService.ScimException(404, null, "Schema not found: " + id);
    }

    // ---------------------------------------------------------------- users

    @GetMapping(value = "/Users", produces = SCIM_JSON)
    public Map<String, Object> listUsers(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(required = false) String filter,
            @RequestParam(required = false) Integer startIndex,
            @RequestParam(required = false) Integer count,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortOrder,
            @RequestParam(required = false) String attributes,
            @RequestParam(required = false) String excludedAttributes) {
        service.authorize(auth);
        return service.listUsers(filter, startIndex, count, sortBy, sortOrder,
                attributes, excludedAttributes);
    }

    @PostMapping(value = "/Users", produces = SCIM_JSON)
    public ResponseEntity<Map<String, Object>> createUser(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode body) {
        service.authorize(auth);
        return ResponseEntity.status(HttpStatus.CREATED)
                .contentType(MediaType.parseMediaType(SCIM_JSON)).body(service.createUser(body));
    }

    @GetMapping(value = "/Users/{id}", produces = SCIM_JSON)
    public ResponseEntity<Map<String, Object>> getUser(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch,
            @RequestParam(required = false) String attributes,
            @RequestParam(required = false) String excludedAttributes,
            @PathVariable String id) {
        service.authorize(auth);
        return withEtag(service.getUser(id, attributes, excludedAttributes),
                ifNoneMatch);
    }

    @PutMapping(value = "/Users/{id}", produces = SCIM_JSON)
    public ResponseEntity<Map<String, Object>> replaceUser(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @PathVariable String id, @RequestBody JsonNode body) {
        service.authorize(auth);
        return withEtag(service.replaceUser(id, body, ifMatch), null);
    }

    @PatchMapping(value = "/Users/{id}", produces = SCIM_JSON)
    public ResponseEntity<Map<String, Object>> patchUser(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @PathVariable String id, @RequestBody JsonNode body) {
        service.authorize(auth);
        return withEtag(service.patchUser(id, body, ifMatch), null);
    }

    @DeleteMapping("/Users/{id}")
    public ResponseEntity<Void> deleteUser(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @PathVariable String id) {
        service.authorize(auth);
        service.deleteUser(id, ifMatch);
        return ResponseEntity.noContent().build();
    }

    // ---------------------------------------------------------------- groups

    @GetMapping(value = "/Groups", produces = SCIM_JSON)
    public Map<String, Object> listGroups(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(required = false) String filter,
            @RequestParam(required = false) Integer startIndex,
            @RequestParam(required = false) Integer count,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortOrder,
            @RequestParam(required = false) String attributes,
            @RequestParam(required = false) String excludedAttributes) {
        service.authorize(auth);
        return service.listGroups(filter, startIndex, count, sortBy, sortOrder,
                attributes, excludedAttributes);
    }

    @PostMapping(value = "/Groups", produces = SCIM_JSON)
    public ResponseEntity<Map<String, Object>> createGroup(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode body) {
        service.authorize(auth);
        return ResponseEntity.status(HttpStatus.CREATED)
                .contentType(MediaType.parseMediaType(SCIM_JSON)).body(service.createGroup(body));
    }

    @GetMapping(value = "/Groups/{id}", produces = SCIM_JSON)
    public ResponseEntity<Map<String, Object>> getGroup(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch,
            @RequestParam(required = false) String attributes,
            @RequestParam(required = false) String excludedAttributes,
            @PathVariable String id) {
        service.authorize(auth);
        return withEtag(service.getGroup(id, attributes, excludedAttributes),
                ifNoneMatch);
    }

    @PutMapping(value = "/Groups/{id}", produces = SCIM_JSON)
    public ResponseEntity<Map<String, Object>> replaceGroup(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @PathVariable String id, @RequestBody JsonNode body) {
        service.authorize(auth);
        return withEtag(service.replaceGroup(id, body, ifMatch), null);
    }

    @PatchMapping(value = "/Groups/{id}", produces = SCIM_JSON)
    public ResponseEntity<Map<String, Object>> patchGroup(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @PathVariable String id, @RequestBody JsonNode body) {
        service.authorize(auth);
        return withEtag(service.patchGroup(id, body, ifMatch), null);
    }

    @DeleteMapping("/Groups/{id}")
    public ResponseEntity<Void> deleteGroup(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @PathVariable String id) {
        service.authorize(auth);
        service.deleteGroup(id, ifMatch);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/Bulk", produces = SCIM_JSON)
    public Map<String, Object> bulk(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode body) {
        service.authorize(auth);
        return service.bulk(body);
    }

    @PostMapping(value = "/Users/.search", produces = SCIM_JSON)
    public Map<String, Object> searchUsers(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode body) {
        service.authorize(auth);
        return service.search(true, body);
    }

    @PostMapping(value = "/Groups/.search", produces = SCIM_JSON)
    public Map<String, Object> searchGroups(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode body) {
        service.authorize(auth);
        return service.search(false, body);
    }

    private ResponseEntity<Map<String, Object>> withEtag(
            Map<String, Object> body, String ifNoneMatch) {
        // Prefer meta.version (ETag of the full resource): with attribute
        // projection the body is a subset, and hashing it would produce a
        // header ETag that If-Match (checked against the full view)
        // rejects with 412.
        String etag = body.get("meta") instanceof Map<?, ?> meta
                && meta.get("version") instanceof String version
                ? version : service.etag(body);
        if (service.ifNoneMatchMatches(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .header("ETag", etag).build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(SCIM_JSON))
                .header("ETag", etag).body(body);
    }

    @ExceptionHandler(ScimService.ScimException.class)
    public ResponseEntity<Map<String, Object>> handleScim(ScimService.ScimException e) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("schemas", List.of(ScimService.ERROR_SCHEMA));
        if (e.scimType() != null) {
            error.put("scimType", e.scimType());
        }
        error.put("detail", e.getMessage());
        error.put("status", String.valueOf(e.status()));
        return ResponseEntity.status(e.status())
                .contentType(MediaType.parseMediaType(SCIM_JSON)).body(error);
    }

    private Map<String, Object> listOf(List<Map<String, Object>> resources) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("schemas", List.of(ScimService.LIST_SCHEMA));
        response.put("totalResults", resources.size());
        response.put("startIndex", 1);
        response.put("itemsPerPage", resources.size());
        response.put("Resources", resources);
        return response;
    }

    private Map<String, Object> resourceType(String name, String endpoint, String schema) {
        Map<String, Object> type = new LinkedHashMap<>();
        type.put("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:ResourceType"));
        type.put("id", name);
        type.put("name", name);
        type.put("endpoint", endpoint);
        type.put("schema", schema);
        if ("User".equals(name)) {
            type.put("schemaExtensions", List.of(
                    Map.of("schema", ScimService.ENTERPRISE_SCHEMA, "required", false),
                    Map.of("schema", ScimService.WSO2_SCHEMA, "required", false)));
        }
        type.put("meta", Map.of("resourceType", "ResourceType",
                "location", "/scim/v2/ResourceTypes/" + name));
        return type;
    }

    private Map<String, Object> userSchema() {
        return schema(ScimService.USER_SCHEMA, "User", List.of(
                attribute("userName", "string", true), attribute("externalId", "string", false),
                attribute("displayName", "string", false), attribute("active", "boolean", false),
                attribute("title", "string", false), attribute("emails", "complex", false),
                attribute("name", "complex", false), attribute("groups", "complex", false)));
    }

    private Map<String, Object> groupSchema() {
        return schema(ScimService.GROUP_SCHEMA, "Group", List.of(
                attribute("displayName", "string", true), attribute("externalId", "string", false),
                attribute("members", "complex", false)));
    }

    private Map<String, Object> schema(String id, String name, List<Map<String, Object>> attributes) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:Schema"));
        schema.put("id", id);
        schema.put("name", name);
        schema.put("attributes", attributes);
        schema.put("meta", Map.of("resourceType", "Schema", "location", "/scim/v2/Schemas/" + id));
        return schema;
    }

    private Map<String, Object> attribute(String name, String type, boolean required) {
        Map<String, Object> attribute = new LinkedHashMap<>();
        attribute.put("name", name);
        attribute.put("type", type);
        attribute.put("multiValued", "complex".equals(type));
        attribute.put("required", required);
        attribute.put("caseExact", false);
        attribute.put("mutability", "readWrite");
        attribute.put("returned", "default");
        attribute.put("uniqueness", required ? "server" : "none");
        return attribute;
    }
}
