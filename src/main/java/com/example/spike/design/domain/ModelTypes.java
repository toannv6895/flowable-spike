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

    public static final List<String> ALL = List.of(FORM, PAGE, SERVICE, DATA_DICTIONARY,
            DATA_OBJECT, MASTER_DATA, SLA, BPMN, CMMN, DMN, EVENT, CHANNEL, DOCUMENT, TEMPLATE);

    private ModelTypes() {
    }

    public static boolean isKnown(String type) {
        return type != null && ALL.contains(type);
    }
}
