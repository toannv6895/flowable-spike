package com.example.spike.serviceregistry.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.OpenApiImporter;
import com.example.spike.serviceregistry.domain.OperationTypes;
import com.example.spike.serviceregistry.domain.ParameterTypes;
import com.example.spike.serviceregistry.api.RegistryDefaults;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.api.ServiceTypes;
import com.example.spike.serviceregistry.execution.HttpMethods;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/** Imports an OpenAPI 3 JSON document as a REST service definition. */
@Component
public class OpenApiImporterImpl implements OpenApiImporter {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public ServiceDefinition importDefinition(String key, String openApiJson) {
        try {
            JsonNode root = objectMapper.readTree(openApiJson);
            String baseUrl = root.path("servers").path(0).path("url").asText("");
            String title = root.path("info").path("title").asText(key);
            Map<String, ServiceDefinition.OperationDefinition> operations = new LinkedHashMap<>();
            root.path("paths").properties().forEach(pathEntry -> {
                String path = pathEntry.getKey();
                pathEntry.getValue().properties().forEach(methodEntry -> {
                    String method = methodEntry.getKey().toUpperCase();
                    if (!List.of(HttpMethods.GET, HttpMethods.POST, HttpMethods.PUT, HttpMethods.PATCH, HttpMethods.DELETE).contains(method)) {
                        return;
                    }
                    JsonNode op = methodEntry.getValue();
                    String operationKey = op.path("operationId").asText(
                            method.toLowerCase() + path.replaceAll("[^A-Za-z0-9]+", "_"));
                    List<ServiceDefinition.ParameterDef> inputs = new ArrayList<>();
                    op.path("parameters").forEach(param -> inputs.add(new ServiceDefinition.ParameterDef(
                            param.path("name").asText(),
                            param.path("schema").path("type").asText(ParameterTypes.STRING),
                            param.path("required").asBoolean(false),
                            null)));
                    String type = HttpMethods.GET.equals(method) ? OperationTypes.LOOKUP : OperationTypes.EXECUTE;
                    operations.put(operationKey, new ServiceDefinition.OperationDefinition(
                            operationKey, type, method, path, Map.of(), null,
                            inputs, List.of(), List.of(), null, null, null));
                });
            });
            if (operations.isEmpty()) {
                throw new ServiceRegistryException(ErrorCodes.OPENAPI_INVALID, 400, "No operations found in OpenAPI document");
            }
            return new ServiceDefinition(key, title, ServiceTypes.REST, RegistryDefaults.DEFAULT_TENANT, 0, baseUrl,
                    ServiceDefinition.AuthProfile.none(), List.of(), operations);
        } catch (ServiceRegistryException e) {
            throw e;
        } catch (Exception e) {
            // Do not leak raw parser detail to clients (W3-SVC-2).
            throw new ServiceRegistryException(ErrorCodes.OPENAPI_INVALID, 400, "OpenAPI document is not valid JSON");
        }
    }
}
