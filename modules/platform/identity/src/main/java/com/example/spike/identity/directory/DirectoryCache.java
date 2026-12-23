package com.example.spike.identity.directory;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

/** Small TTL cache so picker/assignment requests do not hit Graph/LDAP/SCIM every time. */
@Component
public class DirectoryCache {
    private record Entry(Object value, Instant expiresAt) {}

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final DirectoryProperties properties;

    public DirectoryCache(DirectoryProperties properties) {
        this.properties = properties;
    }

    @SuppressWarnings("unchecked")
    public <T> T get(String key, Supplier<T> loader) {
        long ttl = properties.getCacheTtlSeconds();
        if (ttl <= 0) {
            return loader.get();
        }
        Entry hit = entries.get(key);
        if (hit != null && hit.expiresAt().isAfter(Instant.now())) {
            return (T) hit.value();
        }
        T value = loader.get();
        entries.put(key, new Entry(value, Instant.now().plus(Duration.ofSeconds(ttl))));
        return value;
    }

    public void invalidateAll() {
        entries.clear();
    }
}
