package com.example.spike.eventregistry.http;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.eventregistry.api.EventRegistryException;
import com.example.spike.eventregistry.api.PublishRequest;
import com.example.spike.eventregistry.api.ValidationProblem;
import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventAccessControl;
import com.example.spike.eventregistry.application.EventDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.application.MappingDefinitionService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.eventregistry.domain.MappingDefinition;
import com.example.spike.eventregistry.engine.EngineJsonGenerator;
import com.example.spike.eventregistry.engine.MappingXmlGenerator;
import com.example.spike.eventregistry.external.ChannelPollService;
import com.example.spike.eventregistry.domain.ErrorCodes;
import com.example.spike.form.api.ComponentPermissions;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.flowable.eventregistry.api.EventRepositoryService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Channel/Event management + runtime API (EVT-01..05). Identity headers
 * stand in for OIDC; event/mapping/runtime need access-events, channels
 * need access-channels. The webhook endpoint authenticates per channel
 * (API key / HMAC via secret:// reference) instead of identity headers.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class EventRegistryController {

    private final EventDefinitionService eventService;
    private final ChannelDefinitionService channelService;
    private final MappingDefinitionService mappingService;
    private final EventRuntimeService runtimeService;
    private final EventAccessControl accessControl;
    private final EngineJsonGenerator jsonGenerator;
    private final MappingXmlGenerator xmlGenerator;
    private final EventRepositoryService eventRepositoryService;
    private final ChannelPollService channelPollService;
    private final ComponentPermissions componentPermissions;

    public EventRegistryController(EventDefinitionService eventService,
                                   ChannelDefinitionService channelService,
                                   MappingDefinitionService mappingService,
                                   EventRuntimeService runtimeService,
                                   EventAccessControl accessControl,
                                   EngineJsonGenerator jsonGenerator,
                                   MappingXmlGenerator xmlGenerator,
                                   EventRepositoryService eventRepositoryService,
                                   ChannelPollService channelPollService,
                                   ComponentPermissions componentPermissions) {
        this.eventService = eventService;
        this.channelService = channelService;
        this.mappingService = mappingService;
        this.runtimeService = runtimeService;
        this.accessControl = accessControl;
        this.jsonGenerator = jsonGenerator;
        this.xmlGenerator = xmlGenerator;
        this.eventRepositoryService = eventRepositoryService;
        this.channelPollService = channelPollService;
        this.componentPermissions = componentPermissions;
    }

    /**
     * Component permission on publish/send (matrix adv-1): a form/page
     * button naming itself via componentRef must declare exactly this
     * channel/event publish and the caller must be in its
     * permissionGroups. A ref-less management call is denied when some
     * component protects this publish with groups the caller lacks, so
     * omitting the ref is not a bypass; unprotected publishes pass as
     * before. A header-derived identity is never system (P0 DL-P0-03),
     * so no caller skips this check by omitting identity headers.
     */
    private void requireComponentPermission(EventAccessControl.Identity identity,
                                            PublishRequest request) {
        if (request == null) {
            return;
        }
        var refNode = request.componentRef() == null ? null
                : new tools.jackson.databind.ObjectMapper()
                        .valueToTree(request.componentRef());
        var denial = componentPermissions.checkAction(
                identity.effectiveTenant(), identity.groups(),
                identity.isSystem(), refNode,
                ComponentPermissions.ActionRequest.eventPublish(
                        request.channelKey(), request.eventKey()),
                false);
        if (denial != null) {
            throw new EventRegistryException(
                    denial.status() == 403 ? ErrorCodes.FORBIDDEN
                            : ErrorCodes.PAYLOAD_INVALID,
                    denial.status(), denial.message(),
                    List.of(new ValidationProblem(denial.problemId(), null,
                            denial.message())));
        }
    }

    @GetMapping(ApiPaths.EVENTS)
    public List<EventDefinition> listEvents(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return eventService.list(identity.effectiveTenant());
    }

    @PostMapping(ApiPaths.EVENTS)
    public EventDefinition createEvent(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody JsonNode content) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return eventService.deploy(identity.effectiveTenant(), content);
    }

    @GetMapping(ApiPaths.EVENT)
    public EventDefinition getEvent(@PathVariable String key,
            @RequestParam(required = false) Integer version,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return eventService.getRequired(identity.effectiveTenant(), key, version);
    }

    @PutMapping(ApiPaths.EVENT)
    public EventDefinition updateEvent(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody JsonNode content) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return eventService.deploy(identity.effectiveTenant(), content);
    }

    @DeleteMapping(ApiPaths.EVENT)
    public ResponseEntity<Void> deleteEvent(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        eventService.delete(identity.effectiveTenant(), key);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(ApiPaths.EVENT_VERSIONS)
    public List<EventDefinition> eventVersions(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return eventService.versions(identity.effectiveTenant(), key);
    }

    @PostMapping(ApiPaths.EVENT_VALIDATE)
    public Map<String, Object> validateEvent(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody JsonNode content) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        List<ValidationProblem> problems = eventService.validate(content);
        return Map.of("valid", problems.isEmpty(), "validations", problems);
    }

    @GetMapping(ApiPaths.CHANNELS)
    public List<ChannelDefinition> listChannels(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessChannels(identity);
        return channelService.list(identity.effectiveTenant());
    }

    @PostMapping(ApiPaths.CHANNELS)
    public ChannelDefinition createChannel(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody JsonNode content) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessChannels(identity);
        return channelService.deploy(identity.effectiveTenant(), content);
    }

    @GetMapping(ApiPaths.CHANNEL)
    public ChannelDefinition getChannel(@PathVariable String key,
            @RequestParam(required = false) Integer version,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessChannels(identity);
        return channelService.getRequired(identity.effectiveTenant(), key, version);
    }

    @PutMapping(ApiPaths.CHANNEL)
    public ChannelDefinition updateChannel(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody JsonNode content) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessChannels(identity);
        return channelService.deploy(identity.effectiveTenant(), content);
    }

    @DeleteMapping(ApiPaths.CHANNEL)
    public ResponseEntity<Void> deleteChannel(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessChannels(identity);
        channelService.delete(identity.effectiveTenant(), key);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(ApiPaths.CHANNEL_VERSIONS)
    public List<ChannelDefinition> channelVersions(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessChannels(identity);
        return channelService.versions(identity.effectiveTenant(), key);
    }

    @PostMapping(ApiPaths.CHANNEL_VALIDATE)
    public Map<String, Object> validateChannel(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody JsonNode content) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessChannels(identity);
        List<ValidationProblem> problems = channelService.validate(content);
        return Map.of("valid", problems.isEmpty(), "validations", problems);
    }

    @GetMapping(ApiPaths.MAPPINGS)
    public List<MappingDefinition> listMappings(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return mappingService.list(identity.effectiveTenant());
    }

    @PostMapping(ApiPaths.MAPPINGS)
    public MappingDefinition createMapping(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody JsonNode content) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return mappingService.deploy(identity.effectiveTenant(), content);
    }

    @GetMapping(ApiPaths.MAPPING)
    public MappingDefinition getMapping(@PathVariable String key,
            @RequestParam(required = false) Integer version,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return mappingService.getRequired(identity.effectiveTenant(), key, version);
    }

    @PutMapping(ApiPaths.MAPPING)
    public MappingDefinition updateMapping(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody JsonNode content) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return mappingService.deploy(identity.effectiveTenant(), content);
    }

    @DeleteMapping(ApiPaths.MAPPING)
    public ResponseEntity<Void> deleteMapping(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        mappingService.delete(identity.effectiveTenant(), key);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(ApiPaths.MAPPING_VERSIONS)
    public List<MappingDefinition> mappingVersions(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return mappingService.versions(identity.effectiveTenant(), key);
    }

    @PostMapping(ApiPaths.MAPPING_VALIDATE)
    public Map<String, Object> validateMapping(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody JsonNode content) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        List<ValidationProblem> problems = mappingService.validate(content);
        return Map.of("valid", problems.isEmpty(), "validations", problems);
    }

    @GetMapping(value = ApiPaths.EVENT_ENGINE_JSON, produces = MediaType.APPLICATION_JSON_VALUE)
    public String eventEngineJson(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return jsonGenerator.eventJson(
                eventService.getRequired(identity.effectiveTenant(), key, null));
    }

    @GetMapping(value = ApiPaths.CHANNEL_ENGINE_JSON, produces = MediaType.APPLICATION_JSON_VALUE)
    public String channelEngineJson(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessChannels(identity);
        return jsonGenerator.channelJson(
                channelService.getRequired(identity.effectiveTenant(), key, null));
    }

    @PostMapping(ApiPaths.CHANNEL_TEST_CONNECTION)
    public Map<String, Object> testConnection(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessChannels(identity);
        return runtimeService.testConnection(identity.effectiveTenant(), key);
    }

    @GetMapping(value = ApiPaths.MAPPING_XML_SNIPPET, produces = MediaType.TEXT_PLAIN_VALUE)
    public String mappingXmlSnippet(@PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return xmlGenerator.snippet(
                mappingService.getRequired(identity.effectiveTenant(), key, null));
    }

    @PostMapping(ApiPaths.RUNTIME_PUBLISH)
    public EventRuntimeService.PublishResult publish(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody PublishRequest request) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        requireComponentPermission(identity, request);
        return runtimeService.publishInbound(identity.effectiveTenant(), request.channelKey(),
                request.eventKey(), request.payload(), request.dedupKey(), "api");
    }

    @PostMapping(ApiPaths.RUNTIME_SEND)
    public EventRuntimeService.PublishResult send(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody PublishRequest request) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        requireComponentPermission(identity, request);
        return runtimeService.sendOutbound(identity.effectiveTenant(), request.channelKey(),
                request.eventKey(), request.payload(), request.dedupKey(), "api");
    }

    /** Manual poll trigger for inbound SQS/Email channels (ops + test). */
    @PostMapping(ApiPaths.RUNTIME_POLL)
    public Map<String, Object> poll(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody PublishRequest request) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return channelPollService.pollOnce(identity.effectiveTenant(), request.channelKey());
    }

    @GetMapping(ApiPaths.RUNTIME_AUDIT)
    public List<EventRuntimeService.AuditView> audit(
            @RequestParam(required = false) String eventKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return runtimeService.auditList(identity.effectiveTenant(), eventKey);
    }

    /** Latest event/channel definitions actually deployed in the OSS engine. */
    @GetMapping(ApiPaths.RUNTIME_DEPLOYED)
    public Map<String, Object> deployed(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        String tenantId = identity.effectiveTenant();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tenantId", tenantId);
        result.put("events", eventRepositoryService.createEventDefinitionQuery()
                .tenantId(tenantId).latestVersion().list().stream()
                .map(d -> Map.of("key", d.getKey(), "name", String.valueOf(d.getName()),
                        "version", d.getVersion(), "deploymentId", d.getDeploymentId()))
                .toList());
        result.put("channels", eventRepositoryService.createChannelDefinitionQuery()
                .tenantId(tenantId).latestVersion().list().stream()
                .map(d -> Map.of("key", d.getKey(), "name", String.valueOf(d.getName()),
                        "version", d.getVersion(), "type", String.valueOf(d.getType()),
                        "deploymentId", d.getDeploymentId()))
                .toList());
        return result;
    }

    /**
     * Inbound REST webhook. Tenant defaults to "default" and can be given
     * as ?tenant=; authentication uses the channel's configured header.
     */
    @PostMapping(ApiPaths.WEBHOOK)
    public EventRuntimeService.PublishResult webhook(@PathVariable String channelKey,
            @RequestParam(required = false, defaultValue = "default") String tenant,
            @RequestHeader Map<String, String> headers,
            @RequestBody(required = false) String rawBody) {
        ChannelDefinition channel = channelService.getRequired(tenant, channelKey, null);
        String authHeader = channel.authHeader() == null ? "X-Api-Key" : channel.authHeader();
        String authValue = headers.entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase(authHeader))
                .map(Map.Entry::getValue).findFirst().orElse(null);
        String dedupKey = headers.entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase("X-Dedup-Key"))
                .map(Map.Entry::getValue).findFirst().orElse(null);
        return runtimeService.receiveWebhook(tenant, channelKey, authValue, rawBody, dedupKey);
    }
}
