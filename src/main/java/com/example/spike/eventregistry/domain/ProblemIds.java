package com.example.spike.eventregistry.domain;

/** Validation problem identifiers (stable, shown in the editor UI). */
public final class ProblemIds {
    public static final String KEY_REQUIRED = "keyRequired";
    public static final String KEY_INVALID = "keyInvalid";
    public static final String NAME_REQUIRED = "nameRequired";
    public static final String FIELD_NAME_REQUIRED = "fieldNameRequired";
    public static final String FIELD_NAME_DUPLICATE = "fieldNameDuplicate";
    public static final String FIELD_TYPE_INVALID = "fieldTypeInvalid";
    public static final String FIELD_CORRELATION_TYPE_INVALID = "correlationFieldTypeInvalid";
    public static final String DATA_DICTIONARY_KEY_REQUIRED = "dataDictionaryKeyRequired";
    public static final String DIRECTION_INVALID = "directionInvalid";
    public static final String CHANNEL_TYPE_INVALID = "channelTypeInvalid";
    public static final String EVENT_KEY_REQUIRED = "eventKeyRequired";
    public static final String DESTINATION_REQUIRED = "destinationRequired";
    public static final String FORMAT_INVALID = "formatInvalid";
    public static final String DETECTION_MODE_INVALID = "detectionModeInvalid";
    public static final String DETECTION_VALUE_REQUIRED = "detectionValueRequired";
    public static final String AUTH_MODE_INVALID = "authModeInvalid";
    public static final String SECRET_REFERENCE_INVALID = "secretReferenceInvalid";
    public static final String PLAIN_SECRET_NOT_ALLOWED = "plainSecretNotAllowed";
    public static final String WEBHOOK_URL_REQUIRED = "webhookUrlRequired";
    public static final String WEBHOOK_URL_INVALID = "webhookUrlInvalid";
    public static final String BROKER_OPTION_REQUIRED = "brokerOptionRequired";
    public static final String CONCURRENCY_INVALID = "concurrencyInvalid";
    public static final String MAPPING_SCOPE_INVALID = "mappingScopeInvalid";
    public static final String MAPPING_FIELD_REQUIRED = "mappingFieldRequired";
    public static final String MAPPING_VARIABLE_REQUIRED = "mappingVariableRequired";
    public static final String MAPPING_DIRECTION_INVALID = "mappingDirectionInvalid";
    public static final String PAYLOAD_FIELD_REQUIRED = "payloadFieldRequired";
    public static final String PAYLOAD_FIELD_TYPE_MISMATCH = "payloadFieldTypeMismatch";
    public static final String CORRELATION_VALUE_REQUIRED = "correlationValueRequired";
    public static final String DIRECTION_NOT_SUPPORTED = "directionNotSupported";
    public static final String CHANNEL_OPTION_REQUIRED = "channelOptionRequired";
    public static final String CHANNEL_OPTION_INVALID = "channelOptionInvalid";

    private ProblemIds() {
    }
}
