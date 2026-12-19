package com.example.spike.design.domain;

import java.util.List;

/** Registry of model types the Design shell knows how to list and open. */
public final class ModelTypes {
    public static final String FORM = "form";
    public static final String PAGE = "page";
    public static final String SERVICE = "service";
    public static final String DATA_DICTIONARY = "dataDictionary";
    public static final String DATA_OBJECT = "dataObject";
    public static final String MASTER_DATA = "masterData";
    public static final String SLA = "sla";
    public static final String BPMN = "bpmn";
    public static final String CMMN = "cmmn";
    public static final String DMN = "dmn";
    public static final String EVENT = "event";
    public static final String CHANNEL = "channel";
    public static final String DOCUMENT = "document";
    public static final String TEMPLATE = "template";
    // Model types đợt 1 (observed demo types): action/query own
    // versioned definition tables; security/sequence wrap the existing
    // design registries. Type strings match the demo model types.
    public static final String ACTION = "action";
    public static final String QUERY = "query";
    public static final String SECURITY = "security";
    public static final String SEQUENCE = "sequence";
    // Model types đợt 2 (observed demo types 2026-12-18 evening):
    // dashboardComponent/notification/decisionService, each with its
    // own versioned definition table. Type strings match the demo.
    public static final String DASHBOARD_COMPONENT = "dashboardComponent";
    public static final String NOTIFICATION = "notification";
    public static final String DECISION_SERVICE = "decisionService";

    public static final List<String> ALL = List.of(FORM, PAGE, SERVICE, DATA_DICTIONARY,
            DATA_OBJECT, MASTER_DATA, SLA, BPMN, CMMN, DMN, EVENT, CHANNEL, DOCUMENT, TEMPLATE,
            ACTION, QUERY, SECURITY, SEQUENCE,
            DASHBOARD_COMPONENT, NOTIFICATION, DECISION_SERVICE);

    private ModelTypes() {
    }

    public static boolean isKnown(String type) {
        return type != null && ALL.contains(type);
    }
}
