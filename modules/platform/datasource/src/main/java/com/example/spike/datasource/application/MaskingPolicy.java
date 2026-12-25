package com.example.spike.datasource.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.example.spike.datasource.api.FieldDescriptor;
import com.example.spike.datasource.api.Masking;

/** Applies declared masking to output rows, server-side. */
@Component
public class MaskingPolicy {

    static final String FULL_MASK = "•••";

    public Map<String, Object> apply(Map<String, Object> row,
                                     List<FieldDescriptor> fields,
                                     boolean unmaskAllowed) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (FieldDescriptor field : fields) {
            Object value = row.get(field.key());
            out.put(field.key(), unmaskAllowed
                    ? value : mask(value, field.masking()));
        }
        return out;
    }

    public Object mask(Object value, Masking masking) {
        if (value == null || masking == Masking.NONE) {
            return value;
        }
        if (masking == Masking.FULL) {
            return FULL_MASK;
        }
        String text = String.valueOf(value);
        if (text.length() <= 2) {
            return FULL_MASK;
        }
        if (text.contains("@")) {
            int at = text.indexOf('@');
            return text.charAt(0) + "***" + text.substring(at);
        }
        return text.charAt(0) + "***" + text.charAt(text.length() - 1);
    }
}
