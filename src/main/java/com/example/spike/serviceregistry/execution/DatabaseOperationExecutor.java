package com.example.spike.serviceregistry.execution;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.domain.ErrorCodes;
import com.example.spike.serviceregistry.domain.ErrorMapping;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import com.example.spike.serviceregistry.domain.ServiceTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

/** Executes DATABASE operations: parameterized SELECT-only queries. */
@Component
public class DatabaseOperationExecutor implements OperationExecutor {

    private final DataSource dataSource;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DatabaseOperationExecutor(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public String serviceType() {
        return ServiceTypes.DATABASE;
    }

    @Override
    public JsonNode execute(ServiceDefinition definition, ServiceDefinition.OperationDefinition operation,
                            Map<String, Object> inputs, List<ErrorMapping> errorMappings) {
        if (operation.sql() == null || operation.sql().isBlank()) {
            throw new ServiceRegistryException(ErrorCodes.DEFINITION_INVALID, 400, "DATABASE operation requires sql");
        }
        String sql = operation.sql().trim();
        if (!sql.toLowerCase().startsWith("select")) {
            throw new ServiceRegistryException(ErrorCodes.SQL_NOT_ALLOWED, 403,
                    "Only SELECT queries are allowed in database services");
        }
        List<Map<String, Object>> rows = new NamedParameterJdbcTemplate(dataSource).queryForList(sql, inputs)
                .stream()
                .map(row -> {
                    Map<String, Object> normalized = new LinkedHashMap<>();
                    row.forEach((k, v) -> normalized.put(k.toLowerCase(), v));
                    return normalized;
                })
                .toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rows", rows);
        result.put("count", rows.size());
        if (!rows.isEmpty()) {
            result.putAll(rows.get(0));
        }
        return objectMapper.valueToTree(result);
    }
}
