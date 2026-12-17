package com.example.spike.eventregistry.domain;

import java.util.Set;

/** Channel adapter types, directions, payload types and detection modes. */
public final class ChannelTypes {
    public static final String INTERNAL = "internal";
    public static final String REST = "rest";
    public static final String KAFKA = "kafka";
    public static final String RABBITMQ = "rabbitmq";
    public static final String JMS = "jms";
    public static final String SQS = "sqs";
    public static final String SNS = "sns";
    public static final String EMAIL = "email";
    public static final String CAMEL = "camel";
    public static final Set<String> ALL =
            Set.of(INTERNAL, REST, KAFKA, RABBITMQ, JMS, SQS, SNS, EMAIL, CAMEL);
    public static final Set<String> BROKER = Set.of(KAFKA, RABBITMQ, JMS);
    /** EVT-06/07 types served by our external adapters, not the OSS engine. */
    public static final Set<String> EXTERNAL = Set.of(SQS, SNS, EMAIL, CAMEL);

    /** Camel components (options.component). File/SQL run for real via
     *  Apache Camel; FTP/SFTP/Azure Service Bus are config-only for now. */
    public static final String CAMEL_FILE = "file";
    public static final String CAMEL_SQL = "sql";
    public static final String CAMEL_FTP = "ftp";
    public static final String CAMEL_SFTP = "sftp";
    public static final String CAMEL_AZURE_SERVICE_BUS = "azureServiceBus";
    public static final Set<String> CAMEL_COMPONENTS =
            Set.of(CAMEL_FILE, CAMEL_SQL, CAMEL_FTP, CAMEL_SFTP, CAMEL_AZURE_SERVICE_BUS);
    public static final Set<String> CAMEL_CONFIG_ONLY_COMPONENTS =
            Set.of(CAMEL_FTP, CAMEL_SFTP, CAMEL_AZURE_SERVICE_BUS);

    public static final String INBOUND = "inbound";
    public static final String OUTBOUND = "outbound";
    public static final Set<String> DIRECTIONS = Set.of(INBOUND, OUTBOUND);

    public static final String FORMAT_JSON = "json";
    public static final String FORMAT_XML = "xml";
    public static final Set<String> FORMATS = Set.of(FORMAT_JSON, FORMAT_XML);

    public static final String DETECT_FIXED = "fixed";
    public static final String DETECT_JSON_FIELD = "jsonField";
    public static final String DETECT_JSON_POINTER = "jsonPointer";
    public static final String DETECT_EXPRESSION = "expression";
    public static final String DETECT_XPATH = "xpath";
    public static final Set<String> DETECTION_MODES =
            Set.of(DETECT_FIXED, DETECT_JSON_FIELD, DETECT_JSON_POINTER, DETECT_EXPRESSION, DETECT_XPATH);

    public static final String AUTH_NONE = "none";
    public static final String AUTH_API_KEY = "apiKey";
    public static final String AUTH_HMAC = "hmac";
    public static final Set<String> AUTH_MODES = Set.of(AUTH_NONE, AUTH_API_KEY, AUTH_HMAC);

    private ChannelTypes() {
    }
}
