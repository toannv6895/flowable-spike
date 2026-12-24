package com.example.spike.recordstore.application;

import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataGrant;

/**
 * Dựng {@link CompiledAccess}/{@link DataGrant} cho test lát C
 * theo tên component của hợp đồng lát A (sqlPredicate, params,
 * readableFieldsUniform, hiddenFields, grants, policyVersion,
 * admin) thay vì đoán thứ tự/kiểu constructor — integrator nối
 * lát A thật không phải sửa test vì hình dạng record.
 */
public final class Gd5GateFixtures {

    private Gd5GateFixtures() {
    }

    public static CompiledAccess access(boolean admin,
                                        Set<String> readableUniform,
                                        Set<String> hidden,
                                        List<DataGrant> grants) {
        Map<String, Object> values = Map.of(
                "sqlPredicate", admin ? "true" : "owner",
                "params", List.of(),
                "readableFieldsUniform", readableUniform,
                "hiddenFields", hidden,
                "matchedGrants", grants,
                "allowed", true,
                "writableFieldsUniform", readableUniform,
                "policyVersion", 7L,
                "adminBypass", admin);
        return construct(CompiledAccess.class, values);
    }

    /** Grant rỗng mọi trường trừ actions nếu component tồn tại. */
    public static DataGrant grant(List<String> actions) {
        return construct(DataGrant.class, Map.of("actions", actions));
    }

    private static <T> T construct(Class<T> type,
                                   Map<String, Object> byName) {
        try {
            RecordComponent[] components = type.getRecordComponents();
            Class<?>[] signature = new Class<?>[components.length];
            Object[] args = new Object[components.length];
            for (int i = 0; i < components.length; i++) {
                signature[i] = components[i].getType();
                Object value = byName.get(components[i].getName());
                args[i] = value != null
                        ? convert(value, signature[i])
                        : defaultValue(signature[i]);
            }
            Constructor<T> ctor = type.getDeclaredConstructor(signature);
            ctor.setAccessible(true);
            return ctor.newInstance(args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "Không dựng được " + type.getSimpleName()
                            + " theo hợp đồng lát A", e);
        }
    }

    private static Object convert(Object value, Class<?> target) {
        if (target.isInstance(value)) {
            return value;
        }
        if (target == long.class && value instanceof Number number) {
            return number.longValue();
        }
        if (target == int.class && value instanceof Number number) {
            return number.intValue();
        }
        if (Set.class.isAssignableFrom(target)
                && value instanceof List<?> list) {
            return Set.copyOf(list);
        }
        if (List.class.isAssignableFrom(target)
                && value instanceof Set<?> set) {
            return List.copyOf(set);
        }
        return value;
    }

    private static Object defaultValue(Class<?> target) {
        if (target == boolean.class) {
            return false;
        }
        if (target == long.class || target == int.class
                || target == short.class || target == byte.class) {
            return target == long.class ? 0L : 0;
        }
        if (target == double.class || target == float.class) {
            return 0.0;
        }
        if (List.class.isAssignableFrom(target)) {
            return List.of();
        }
        if (Set.class.isAssignableFrom(target)) {
            return Set.of();
        }
        if (Map.class.isAssignableFrom(target)) {
            return Map.of();
        }
        if (target == String.class) {
            return "";
        }
        if (target.isEnum()) {
            return target.getEnumConstants()[0];
        }
        if (target.isRecord()) {
            return construct(target, Map.of());
        }
        return null;
    }
}
