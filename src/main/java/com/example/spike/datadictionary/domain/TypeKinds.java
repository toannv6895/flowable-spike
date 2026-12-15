package com.example.spike.datadictionary.domain;

import java.util.Set;

/** Type kinds and primitive type references supported by the data dictionary. */
public final class TypeKinds {
    public static final String PRIMITIVE = "primitive";
    public static final String OBJECT = "object";
    public static final String ARRAY = "array";
    public static final String CONTENT_ITEM = "contentItem";
    public static final String ENUM = "enum";
    public static final Set<String> PRIMITIVES = Set.of(
            "string", "integer", "long", "double", "decimal", "float", "boolean", "date", CONTENT_ITEM);

    private TypeKinds() {
    }
}
