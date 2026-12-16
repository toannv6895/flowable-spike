package com.example.spike.modeling.domain;

import java.util.Set;

/** Model types owned by the Modeling module (DMN + BPMN editors, first wave). */
public final class ModelingTypes {
    public static final String BPMN = "bpmn";
    public static final String DMN = "dmn";
    public static final Set<String> ALL = Set.of(BPMN, DMN);

    private ModelingTypes() {
    }

    public static boolean isSupported(String type) {
        return type != null && ALL.contains(type);
    }
}
