package com.example.spike.eventregistry.application;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.eventregistry.api.EventDefaults;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.eventregistry.domain.MappingDefinition;
import com.example.spike.eventregistry.domain.PayloadField;
import com.example.spike.eventregistry.domain.PayloadTypes;
import com.example.spike.eventregistry.domain.ProblemIds;
import com.example.spike.eventregistry.api.ValidationProblem;
import org.springframework.stereotype.Component;

/**
 * Validation for event/channel/mapping definitions with stable problemIds.
 * Secrets are only accepted as secret:// references; a plain-looking secret
 * option is rejected so credentials never land in a stored model.
 */
@Component
public class DefinitionValidators {

    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z][A-Za-z0-9_-]*");
    private static final Set<String> SECRET_OPTION_NAMES =
            Set.of("password", "secret", "apiKey", "token", "saslPassword", "credential",
                    "accessKey", "secretAccessKey", "connectionString", "privateKey",
                    "credentials");
    private static final Pattern AWS_ACCESS_KEY_PATTERN =
            Pattern.compile("AKIA[0-9A-Z]{16}");
    private static final Set<String> MAPPING_SCOPES = Set.of(
            MappingDefinition.SCOPE_BPMN_START, MappingDefinition.SCOPE_BPMN_CATCH,
            MappingDefinition.SCOPE_BPMN_BOUNDARY, MappingDefinition.SCOPE_BPMN_SEND,
            MappingDefinition.SCOPE_CMMN_LISTENER, MappingDefinition.SCOPE_CMMN_START);
    private static final Set<String> MAPPING_DIRECTIONS = Set.of("in", "out", "correlation");

    public List<ValidationProblem> validateEvent(EventDefinition definition) {
        List<ValidationProblem> problems = new ArrayList<>();
        validateKeyAndName(definition.key(), definition.name(), problems);
        Set<String> seen = new HashSet<>();
        for (PayloadField field : definition.safeFields()) {
            if (field.name() == null || field.name().isBlank()) {
                problems.add(problem(ProblemIds.FIELD_NAME_REQUIRED, "fields",
                        "Payload field name is required"));
                continue;
            }
            if (!seen.add(field.name())) {
                problems.add(problem(ProblemIds.FIELD_NAME_DUPLICATE, field.name(),
                        "Duplicate payload field " + field.name()));
            }
            String type = field.type() == null ? PayloadTypes.STRING : field.type();
            if (!PayloadTypes.ALL.contains(type)) {
                problems.add(problem(ProblemIds.FIELD_TYPE_INVALID, field.name(),
                        "Unknown payload type " + type));
            }
            if (field.isCorrelation() && !PayloadTypes.CORRELATION.contains(type)) {
                problems.add(problem(ProblemIds.FIELD_CORRELATION_TYPE_INVALID, field.name(),
                        "Correlation field must be a scalar type, not " + type));
            }
            if (PayloadTypes.DATA_DICTIONARY.equals(type)
                    && (field.dataDictionaryKey() == null || field.dataDictionaryKey().isBlank())) {
                problems.add(problem(ProblemIds.DATA_DICTIONARY_KEY_REQUIRED, field.name(),
                        "dataDictionary field needs a dataDictionaryKey"));
            }
        }
        return problems;
    }

    public List<ValidationProblem> validateChannel(ChannelDefinition definition) {
        List<ValidationProblem> problems = new ArrayList<>();
        validateKeyAndName(definition.key(), definition.name(), problems);
        if (!ChannelTypes.DIRECTIONS.contains(definition.direction())) {
            problems.add(problem(ProblemIds.DIRECTION_INVALID, "direction",
                    "Direction must be inbound or outbound"));
        }
        if (!ChannelTypes.ALL.contains(definition.type())) {
            problems.add(problem(ProblemIds.CHANNEL_TYPE_INVALID, "type",
                    "Unknown channel type " + definition.type()));
        }
        if (definition.format() != null && !ChannelTypes.FORMATS.contains(definition.format())) {
            problems.add(problem(ProblemIds.FORMAT_INVALID, "format",
                    "Format must be json or xml"));
        }
        if (definition.isInbound()) {
            validateDetection(definition.eventKeyDetectionMode(),
                    definition.eventKeyDetectionValue(), "eventKeyDetection", problems);
            if (definition.tenantDetectionMode() != null) {
                validateDetection(definition.tenantDetectionMode(),
                        definition.tenantDetectionValue(), "tenantDetection", problems);
            }
        }
        String type = definition.type() == null ? "" : definition.type();
        switch (type) {
            case ChannelTypes.INTERNAL -> {
                if (definition.eventKey() == null || definition.eventKey().isBlank()) {
                    problems.add(problem(ProblemIds.EVENT_KEY_REQUIRED, "eventKey",
                            "Internal channel needs the event key it carries"));
                }
            }
            case ChannelTypes.REST -> validateRest(definition, problems);
            case ChannelTypes.KAFKA -> {
                // groupId defaults to channelKey-tenant at deploy time;
                // destination may be replaced by a topicPattern (inbound).
                if (!(definition.isInbound() && definition.option("topicPattern") != null)) {
                    requireDestination(definition, problems);
                }
                validateConcurrency(definition, problems);
                validateIntegerOption(definition, "retryAttempts", problems);
                validateIntegerOption(definition, "retryNumPartitions", problems);
                validateIntegerOption(definition, "retryReplicationFactor", problems);
                validateBooleanOption(definition, "autoCreateTopics", problems);
            }
            case ChannelTypes.RABBITMQ, ChannelTypes.JMS -> {
                requireDestination(definition, problems);
                validateConcurrency(definition, problems);
                validateBooleanOption(definition, "exclusive", problems);
                validateBooleanOption(definition, "durable", problems);
            }
            case ChannelTypes.SQS -> validateSqs(definition, problems);
            case ChannelTypes.SNS -> validateSns(definition, problems);
            case ChannelTypes.EMAIL -> validateEmail(definition, problems);
            case ChannelTypes.CAMEL -> validateCamel(definition, problems);
            default -> {
                // unknown type already reported above
            }
        }
        String authMode = definition.authMode() == null
                ? ChannelTypes.AUTH_NONE : definition.authMode();
        if (!ChannelTypes.AUTH_MODES.contains(authMode)) {
            problems.add(problem(ProblemIds.AUTH_MODE_INVALID, "authMode",
                    "Auth mode must be none, apiKey or hmac"));
        } else if (!ChannelTypes.AUTH_NONE.equals(authMode)) {
            validateChannelAuthSecretReference(definition, authMode, problems);
        }
        definition.safeOptions().forEach((name, value) -> {
            if (value == null || value.isBlank()) {
                return;
            }
            boolean secretName = SECRET_OPTION_NAMES.contains(name)
                    || name.toLowerCase().contains("password")
                    || name.toLowerCase().contains("secret");
            if (secretName && !value.startsWith(EventDefaults.SECRET_REFERENCE_PREFIX)) {
                problems.add(problem(ProblemIds.PLAIN_SECRET_NOT_ALLOWED, "options." + name,
                        "Option " + name + " must be a secret:// reference, not a plain value"));
            }
            if (name.endsWith("SecretRef")
                    && com.example.spike.secrets.api.SecretRefs
                            .tenantName(value) == null) {
                problems.add(problem(ProblemIds.SECRET_REFERENCE_INVALID, "options." + name,
                        "Option " + name + " must be secret://<name> "
                                + "(no env/store path; operator binding "
                                + "decides the backend)"));
            }
            if (AWS_ACCESS_KEY_PATTERN.matcher(value).find()
                    && !value.startsWith(EventDefaults.SECRET_REFERENCE_PREFIX)) {
                problems.add(problem(ProblemIds.PLAIN_SECRET_NOT_ALLOWED, "options." + name,
                        "Option " + name + " looks like a plain AWS access key; "
                                + "use credentialsSecretRef=secret://... instead"));
            }
            if (name.startsWith("custom.")
                    && value.toLowerCase().contains("password=")) {
                problems.add(problem(ProblemIds.PLAIN_SECRET_NOT_ALLOWED, "options." + name,
                        "Custom property " + name + " must not embed a plain password; "
                                + "configure broker credentials server-side"));
            }
        });
        definition.safePayloadMappings().forEach(mapping -> {
            if (mapping.source() == null || mapping.source().isBlank()
                    || mapping.target() == null || mapping.target().isBlank()) {
                problems.add(problem(ProblemIds.MAPPING_FIELD_REQUIRED, "payloadMappings",
                        "Payload mapping needs both source and target"));
            }
        });
        return problems;
    }

    public List<ValidationProblem> validateMapping(MappingDefinition definition) {
        List<ValidationProblem> problems = new ArrayList<>();
        validateKeyAndName(definition.key(), definition.name(), problems);
        if (!MAPPING_SCOPES.contains(definition.scope())) {
            problems.add(problem(ProblemIds.MAPPING_SCOPE_INVALID, "scope",
                    "Unknown mapping scope " + definition.scope()));
        }
        if (definition.eventKey() == null || definition.eventKey().isBlank()) {
            problems.add(problem(ProblemIds.EVENT_KEY_REQUIRED, "eventKey",
                    "Mapping needs an event key"));
        }
        for (MappingDefinition.MappingEntry entry : definition.safeMappings()) {
            if (entry.payloadField() == null || entry.payloadField().isBlank()) {
                problems.add(problem(ProblemIds.MAPPING_FIELD_REQUIRED, "mappings",
                        "Mapping entry needs a payloadField"));
            }
            String direction = entry.direction() == null ? "in" : entry.direction();
            if (!MAPPING_DIRECTIONS.contains(direction)) {
                problems.add(problem(ProblemIds.MAPPING_DIRECTION_INVALID, "mappings",
                        "Mapping direction must be in, out or correlation"));
            } else if ("correlation".equals(direction)) {
                if ((entry.expression() == null || entry.expression().isBlank())
                        && (entry.variable() == null || entry.variable().isBlank())) {
                    problems.add(problem(ProblemIds.MAPPING_VARIABLE_REQUIRED, "mappings",
                            "Correlation mapping needs an expression or variable"));
                }
            } else if (entry.variable() == null || entry.variable().isBlank()) {
                problems.add(problem(ProblemIds.MAPPING_VARIABLE_REQUIRED, "mappings",
                        "Mapping entry needs a variable"));
            }
        }
        return problems;
    }

    private void validateSqs(ChannelDefinition definition, List<ValidationProblem> problems) {
        requireDestination(definition, problems); // queue name or queue URL
        validateIntegerRange(definition, "maxMessages", 1, 10, problems);
        validateIntegerRange(definition, "waitTimeSeconds", 0, 20, problems);
        validateIntegerRange(definition, "visibilityTimeoutSeconds", 0, 43200, problems);
        validateEnumOption(definition, "deletionPolicy",
                Set.of("onSuccess", "always", "never"), problems);
        validateEndpointOption(definition, problems);
    }

    private void validateSns(ChannelDefinition definition, List<ValidationProblem> problems) {
        if (definition.isInbound()) {
            problems.add(problem(ProblemIds.DIRECTION_NOT_SUPPORTED, "direction",
                    "SNS channel is outbound only (topic publish)"));
        }
        requireDestination(definition, problems); // topic ARN
        validateEndpointOption(definition, problems);
    }

    private void validateEmail(ChannelDefinition definition, List<ValidationProblem> problems) {
        requireDestination(definition, problems); // outbound: to; inbound: folder
        if (definition.option("host") == null) {
            problems.add(problem(ProblemIds.CHANNEL_OPTION_REQUIRED, "options.host",
                    (definition.isInbound() ? "IMAP" : "SMTP") + " host is required"));
        }
        validateIntegerRange(definition, "port", 1, 65535, problems);
        validateIntegerRange(definition, "maxMessages", 1, 100, problems);
        validateBooleanOption(definition, "ssl", problems);
        validateBooleanOption(definition, "startTls", problems);
        validateBooleanOption(definition, "onlyUnseen", problems);
        validateBooleanOption(definition, "markSeen", problems);
        validateBooleanOption(definition, "deleteAfterFetch", problems);
        if (definition.option("username") != null
                && definition.option("passwordSecretRef") == null) {
            problems.add(problem(ProblemIds.CHANNEL_OPTION_REQUIRED,
                    "options.passwordSecretRef",
                    "Email username needs passwordSecretRef=secret://..."));
        }
    }

    private void validateCamel(ChannelDefinition definition, List<ValidationProblem> problems) {
        String component = definition.option("component");
        if (component == null) {
            problems.add(problem(ProblemIds.CHANNEL_OPTION_REQUIRED, "options.component",
                    "Camel channel needs options.component (file/sql/ftp/sftp/azureServiceBus)"));
            return;
        }
        if (!ChannelTypes.CAMEL_COMPONENTS.contains(component)) {
            problems.add(problem(ProblemIds.CHANNEL_OPTION_INVALID, "options.component",
                    "Unknown Camel component " + component
                            + " (file/sql run for real; ftp/sftp/azureServiceBus config-only)"));
            return;
        }
        requireDestination(definition, problems); // dir / table / remote dir / queue-topic
        switch (component) {
            case ChannelTypes.CAMEL_SQL -> {
                if (definition.option("jdbcUrl") == null) {
                    problems.add(problem(ProblemIds.CHANNEL_OPTION_REQUIRED, "options.jdbcUrl",
                            "Camel SQL channel needs options.jdbcUrl"));
                }
                String sqlOption = definition.isInbound() ? "sqlQuery" : "sqlStatement";
                if (definition.option(sqlOption) == null) {
                    problems.add(problem(ProblemIds.CHANNEL_OPTION_REQUIRED,
                            "options." + sqlOption,
                            "Camel SQL " + definition.direction() + " needs options." + sqlOption));
                }
            }
            case ChannelTypes.CAMEL_FTP, ChannelTypes.CAMEL_SFTP -> {
                if (definition.option("host") == null) {
                    problems.add(problem(ProblemIds.CHANNEL_OPTION_REQUIRED, "options.host",
                            "Camel " + component + " channel needs options.host "
                                    + "(config-only in this subset)"));
                }
            }
            case ChannelTypes.CAMEL_AZURE_SERVICE_BUS -> {
                if (definition.option("connectionStringSecretRef") == null) {
                    problems.add(problem(ProblemIds.CHANNEL_OPTION_REQUIRED,
                            "options.connectionStringSecretRef",
                            "Azure Service Bus needs connectionStringSecretRef=secret://... "
                                    + "(config-only in this subset)"));
                }
            }
            default -> {
                // file: destination directory is enough
            }
        }
        validateIntegerRange(definition, "pollIntervalMs", 50, 3600000, problems);
    }

    private void validateEndpointOption(ChannelDefinition definition,
                                        List<ValidationProblem> problems) {
        String endpoint = definition.option("endpoint");
        if (endpoint == null) {
            return;
        }
        try {
            URI uri = URI.create(endpoint);
            if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme())) {
                problems.add(problem(ProblemIds.CHANNEL_OPTION_INVALID, "options.endpoint",
                        "AWS endpoint override must be http or https (e.g. LocalStack)"));
            }
        } catch (IllegalArgumentException e) {
            problems.add(problem(ProblemIds.CHANNEL_OPTION_INVALID, "options.endpoint",
                    "AWS endpoint override is not a valid URI"));
        }
    }

    private void validateIntegerRange(ChannelDefinition definition, String name,
                                      int min, int max, List<ValidationProblem> problems) {
        String value = definition.option(name);
        if (value == null) {
            return;
        }
        try {
            int parsed = Integer.parseInt(value.trim());
            if (parsed < min || parsed > max) {
                throw new NumberFormatException("out of range");
            }
        } catch (NumberFormatException e) {
            problems.add(problem(ProblemIds.CHANNEL_OPTION_INVALID, "options." + name,
                    "Option " + name + " must be an integer between " + min + " and " + max));
        }
    }

    private void validateEnumOption(ChannelDefinition definition, String name,
                                    Set<String> allowed, List<ValidationProblem> problems) {
        String value = definition.option(name);
        if (value != null && !allowed.contains(value)) {
            problems.add(problem(ProblemIds.CHANNEL_OPTION_INVALID, "options." + name,
                    "Option " + name + " must be one of " + allowed));
        }
    }

    private void validateRest(ChannelDefinition definition, List<ValidationProblem> problems) {
        if (definition.isInbound()) {
            return; // inbound REST is our webhook endpoint; auth validated separately
        }
        String url = definition.option("url");
        if (url == null) {
            problems.add(problem(ProblemIds.WEBHOOK_URL_REQUIRED, "options.url",
                    "Outbound REST channel needs options.url"));
            return;
        }
        try {
            URI uri = URI.create(url);
            if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme())) {
                problems.add(problem(ProblemIds.WEBHOOK_URL_INVALID, "options.url",
                        "Webhook URL must be http or https"));
            }
        } catch (IllegalArgumentException e) {
            problems.add(problem(ProblemIds.WEBHOOK_URL_INVALID, "options.url",
                    "Webhook URL is not a valid URI"));
        }
    }

    private void requireDestination(ChannelDefinition definition,
                                    List<ValidationProblem> problems) {
        if (definition.destination() == null || definition.destination().isBlank()) {
            problems.add(problem(ProblemIds.DESTINATION_REQUIRED, "destination",
                    "Broker channel needs a destination (topic/queue)"));
        }
    }

    private void validateConcurrency(ChannelDefinition definition,
                                     List<ValidationProblem> problems) {
        String concurrency = definition.option("concurrency");
        if (concurrency == null) {
            return;
        }
        try {
            if (Integer.parseInt(concurrency) < 1) {
                throw new NumberFormatException("not positive");
            }
        } catch (NumberFormatException e) {
            problems.add(problem(ProblemIds.CONCURRENCY_INVALID, "options.concurrency",
                    "Concurrency must be a positive integer"));
        }
    }

    private void validateIntegerOption(ChannelDefinition definition, String name,
                                       List<ValidationProblem> problems) {
        String value = definition.option(name);
        if (value == null) {
            return;
        }
        try {
            if (Integer.parseInt(value) < 0) {
                throw new NumberFormatException("negative");
            }
        } catch (NumberFormatException e) {
            problems.add(problem(ProblemIds.CONCURRENCY_INVALID, "options." + name,
                    "Option " + name + " must be a non-negative integer"));
        }
    }

    private void validateBooleanOption(ChannelDefinition definition, String name,
                                       List<ValidationProblem> problems) {
        String value = definition.option(name);
        if (value != null && !"true".equalsIgnoreCase(value)
                && !"false".equalsIgnoreCase(value)) {
            problems.add(problem(ProblemIds.CONCURRENCY_INVALID, "options." + name,
                    "Option " + name + " must be true or false"));
        }
    }

    private void validateDetection(String mode, String value, String field,
                                   List<ValidationProblem> problems) {
        if (mode == null || mode.isBlank()) {
            return; // defaults to fixed eventKey at runtime
        }
        if (!ChannelTypes.DETECTION_MODES.contains(mode)) {
            problems.add(problem(ProblemIds.DETECTION_MODE_INVALID, field,
                    "Unknown detection mode " + mode));
        } else if (value == null || value.isBlank()) {
            problems.add(problem(ProblemIds.DETECTION_VALUE_REQUIRED, field,
                    "Detection mode " + mode + " needs a value"));
        }
    }

    private void validateSecretReference(String ref, String field,
                                         List<ValidationProblem> problems) {
        if (com.example.spike.secrets.api.SecretRefs
                .tenantName(ref) == null) {
            problems.add(problem(ProblemIds.SECRET_REFERENCE_INVALID, field,
                    "Credential must be secret://<name> (no env/store "
                            + "path; operator binding decides the "
                            + "backend)"));
        }
    }

    /**
     * Channel-auth secret reference with the no-value-leak
     * matrix (design 2026-12-24 §3.4): secret://tenant/<name>
     * is allowed inbound (apiKey/HMAC verify) and outbound
     * HMAC (only a signature leaves), refused outbound apiKey
     * (the value itself would be sent to a designer-chosen
     * destination). Runtime enforces the same matrix, so a
     * definition that predates it still fails closed.
     */
    private void validateChannelAuthSecretReference(
            ChannelDefinition definition, String authMode,
            List<ValidationProblem> problems) {
        String ref = definition.authSecretRef();
        if (com.example.spike.secrets.api.SecretRefs
                .isTenantStoreReference(ref)) {
            boolean allowed = definition.isInbound()
                    || ChannelTypes.AUTH_HMAC.equals(authMode);
            if (!allowed) {
                problems.add(problem(
                        ProblemIds.SECRET_REFERENCE_INVALID,
                        "authSecretRef",
                        "Outbound apiKey must not use "
                                + "secret://tenant/<name> (the "
                                + "value would be sent to the "
                                + "destination); use an operator "
                                + "binding secret://<name> or HMAC"));
            }
            return;
        }
        validateSecretReference(ref, "authSecretRef", problems);
    }

    private void validateKeyAndName(String key, String name, List<ValidationProblem> problems) {
        if (key == null || key.isBlank()) {
            problems.add(problem(ProblemIds.KEY_REQUIRED, "key", "Key is required"));
        } else if (!KEY_PATTERN.matcher(key).matches()) {
            problems.add(problem(ProblemIds.KEY_INVALID, "key",
                    "Key must start with a letter and contain letters, digits, - or _"));
        }
        if (name == null || name.isBlank()) {
            problems.add(problem(ProblemIds.NAME_REQUIRED, "name", "Name is required"));
        }
    }

    private ValidationProblem problem(String problemId, String field, String description) {
        return new ValidationProblem(problemId, field, description);
    }
}
