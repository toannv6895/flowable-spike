package com.example.spike.comments.application;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.example.spike.comments.domain.CommentConstants;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * In-memory SSE fan-out per tenant+scope. Subscribers are registered
 * only after the controller has authenticated the caller and the
 * service has validated the scope belongs to the caller's tenant, so
 * an emitter can never observe another tenant's thread. Events are
 * published after the writing transaction commits — a rolled-back
 * write emits nothing. Single-node only: a multi-node deployment
 * needs a shared bus (or the /changes poll endpoint) instead.
 */
@Component
public class CommentEventHub {

    /** 30 minutes; the client reconnects (and re-authenticates) after. */
    static final long EMITTER_TIMEOUT_MS = 30L * 60 * 1000;

    private final Map<String, List<SseEmitter>> subscribers =
            new ConcurrentHashMap<>();

    public SseEmitter subscribe(String tenantId, String scopeType,
                                String scopeId) {
        String key = key(tenantId, scopeType, scopeId);
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        subscribers.computeIfAbsent(key,
                k -> new CopyOnWriteArrayList<>()).add(emitter);
        Runnable remove = () -> remove(key, emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(error -> remove.run());
        try {
            emitter.send(SseEmitter.event()
                    .name(CommentConstants.EVENT_READY)
                    .data(Map.of("scopeType", scopeType,
                            "scopeId", scopeId)));
        } catch (IOException e) {
            remove.run();
            emitter.completeWithError(e);
        }
        return emitter;
    }

    /** Publishes now, or after commit when a transaction is active. */
    public void publish(String tenantId, String scopeType, String scopeId,
                        String eventName, Object payload) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            dispatch(tenantId, scopeType, scopeId,
                                    eventName, payload);
                        }
                    });
        } else {
            dispatch(tenantId, scopeType, scopeId, eventName, payload);
        }
    }

    private void dispatch(String tenantId, String scopeType, String scopeId,
                          String eventName, Object payload) {
        List<SseEmitter> emitters = subscribers.getOrDefault(
                key(tenantId, scopeType, scopeId), List.of());
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name(eventName)
                        .data(payload));
            } catch (IOException | IllegalStateException e) {
                remove(key(tenantId, scopeType, scopeId), emitter);
            }
        }
    }

    private void remove(String key, SseEmitter emitter) {
        List<SseEmitter> emitters = subscribers.get(key);
        if (emitters != null) {
            emitters.remove(emitter);
            if (emitters.isEmpty()) {
                subscribers.remove(key, emitters);
            }
        }
    }

    private String key(String tenantId, String scopeType, String scopeId) {
        return tenantId + "|" + scopeType + "|" + scopeId;
    }

    /** Visible for tests. */
    int subscriberCount(String tenantId, String scopeType, String scopeId) {
        return subscribers.getOrDefault(key(tenantId, scopeType, scopeId),
                List.of()).size();
    }
}
