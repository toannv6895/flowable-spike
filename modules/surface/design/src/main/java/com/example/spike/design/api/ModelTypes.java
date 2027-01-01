package com.example.spike.design.api;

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
    // Model types đợt 3: user/businessApi observed on the demo
    // (2026-12-19); test is the local test-set model type (the demo
    // stores test sets per model and has no "test" ModelType).
    public static final String USER = "user";
    public static final String BUSINESS_API = "businessApi";
    public static final String TEST = "test";
    // Report designer (own-decision, 2026-12-25): banded report
    // definition stored as model content, rendered server-side.
    public static final String REPORT = "report";
    // Variable extractor (PLAN-20261227 D1): versioned definition
    // in the search module, deployed after bpmn/cmmn in packages.
    public static final String VARIABLE_EXTRACTOR =
            "variableExtractor";

    public static final List<String> ALL = List.of(FORM, PAGE, SERVICE, DATA_DICTIONARY,
            DATA_OBJECT, MASTER_DATA, SLA, BPMN, CMMN, DMN, EVENT, CHANNEL, DOCUMENT, TEMPLATE,
            ACTION, QUERY, SECURITY, SEQUENCE,
            DASHBOARD_COMPONENT, NOTIFICATION, DECISION_SERVICE,
            USER, BUSINESS_API, TEST, REPORT, VARIABLE_EXTRACTOR);

    private ModelTypes() {
    }

    public static boolean isKnown(String type) {
        return type != null && ALL.contains(type);
    }
}
