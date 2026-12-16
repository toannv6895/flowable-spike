package com.example.spike.eventregistry.external;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.eventregistry.domain.ErrorCodes;
import com.example.spike.eventregistry.domain.EventRegistryException;
import com.example.spike.eventregistry.engine.BrokerProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Inbound lifecycle + polling for EVT-06/07 external channels.
 *
 * <p>SQS and Email channels poll on a schedule (options.pollIntervalMs,
 * default 10s) once deployed and enabled server-side; Camel File/SQL run as
 * Camel routes. Deploying a new version replaces the poller/route, deleting
 * stops it — latest-version semantics like broker listeners. Every message
 * goes through {@link EventRuntimeService#receiveExternalRaw/Map} so audit
 * RECEIVED/DUPLICATE/FAILED and correlation behave exactly like webhook /
 * broker inbound. {@link #pollOnce} is the manual/ops trigger (also what
 * tests drive deterministically).
 */
@Service
public class ChannelPollService implements CamelChannelRuntime.InboundHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ChannelPollService.class);
    private static final long DEFAULT_POLL_INTERVAL_MS = 10_000;

    private final ChannelDefinitionService channelService;
    private final EventRuntimeService runtimeService;
    private final AwsChannelClient awsClient;
    private final EmailTransport emailTransport;
    private final CamelChannelRuntime camelRuntime;
    private final BrokerProperties properties;
    private final ExternalChannelService externalChannelService;
    private final ScheduledExecutorService scheduler =
            Executors.newScheduledThreadPool(2, runnable -> {
                Thread thread = new Thread(runnable, "channel-poller");
                thread.setDaemon(true);
                return thread;
            });
    private final Map<String, ScheduledFuture<?>> pollers = new ConcurrentHashMap<>();

    public ChannelPollService(ChannelDefinitionService channelService,
                              EventRuntimeService runtimeService,
                              AwsChannelClient awsClient,
                              EmailTransport emailTransport,
                              CamelChannelRuntime camelRuntime,
                              BrokerProperties properties,
                              ExternalChannelService externalChannelService) {
        this.channelService = channelService;
        this.runtimeService = runtimeService;
        this.awsClient = awsClient;
        this.emailTransport = emailTransport;
        this.camelRuntime = camelRuntime;
        this.properties = properties;
        this.externalChannelService = externalChannelService;
        camelRuntime.setInboundHandler(this);
    }

    /** Follows deploy/delete: replace or stop the poller/route for the key. */
    @EventListener
    public void onChannelLifecycle(ChannelLifecycleEvent event) {
        stopPoller(event.tenantId(), event.channelKey());
        camelRuntime.stopInbound(event.tenantId(), event.channelKey());
        if (event.deleted() || event.definition() == null) {
            return;
        }
        ChannelDefinition channel = event.definition();
        if (!channel.isInbound() || !ChannelTypes.EXTERNAL.contains(channel.type())
                || externalChannelService.blockedReason(channel) != null) {
            return;
        }
        if (ChannelTypes.CAMEL.equals(channel.type())) {
            try {
                camelRuntime.startInbound(channel);
            } catch (RuntimeException e) {
                LOG.warn("Camel inbound route for {} failed: {}",
                        channel.key(), e.getMessage());
            }
            return;
        }
        long interval = pollIntervalMs(channel);
        ScheduledFuture<?> future = scheduler.scheduleWithFixedDelay(() -> {
            try {
                pollChannel(channel);
            } catch (RuntimeException e) {
                LOG.warn("Poll of channel {} failed: {}", channel.key(), e.getMessage());
            }
        }, interval, interval, TimeUnit.MILLISECONDS);
        pollers.put(pollerKey(event.tenantId(), event.channelKey()), future);
        LOG.info("Inbound poller started for {} {} every {}ms",
                channel.type(), channel.key(), interval);
    }

    /**
     * Manual poll trigger (ops API + tests): fetches once from SQS/Email.
     * Camel channels are route-driven, so this reports that honestly.
     */
    public Map<String, Object> pollOnce(String tenant, String channelKey) {
        ChannelDefinition channel = channelService.getRequired(tenant, channelKey, null);
        if (!channel.isInbound() || !ChannelTypes.EXTERNAL.contains(channel.type())) {
            throw new EventRegistryException(ErrorCodes.CHANNEL_NOT_INBOUND, 400,
                    "Channel " + channelKey + " is not an inbound external channel");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("channelKey", channelKey);
        result.put("type", channel.type());
        String blocked = externalChannelService.blockedReason(channel);
        if (blocked != null) {
            result.put("status", "BLOCKED");
            result.put("detail", blocked);
            result.put("received", 0);
            return result;
        }
        if (ChannelTypes.CAMEL.equals(channel.type())) {
            result.put("status", "ROUTE_DRIVEN");
            result.put("detail", "Camel inbound runs as a route (file/sql poll inside "
                    + "Camel); check audit for RECEIVED rows");
            result.put("received", 0);
            return result;
        }
        List<EventRuntimeService.PublishResult> results = pollChannel(channel);
        result.put("status", "OK");
        result.put("received", results.size());
        result.put("results", results);
        return result;
    }

    private List<EventRuntimeService.PublishResult> pollChannel(ChannelDefinition channel) {
        return switch (channel.type()) {
            case ChannelTypes.SQS -> pollSqs(channel);
            case ChannelTypes.EMAIL -> pollEmail(channel);
            default -> List.of();
        };
    }

    private List<EventRuntimeService.PublishResult> pollSqs(ChannelDefinition channel) {
        String deletionPolicy = channel.option("deletionPolicy") == null
                ? "onSuccess" : channel.option("deletionPolicy");
        List<EventRuntimeService.PublishResult> results = new ArrayList<>();
        for (AwsChannelClient.AwsMessage message : awsClient.receiveSqs(channel)) {
            EventRuntimeService.PublishResult result = runtimeService.receiveExternalRaw(
                    channel.effectiveTenant(), channel, message.body(), message.dedupId(),
                    "sqs");
            results.add(result);
            boolean success = "RECEIVED".equals(result.status()) || result.duplicate();
            if ("always".equals(deletionPolicy)
                    || ("onSuccess".equals(deletionPolicy) && success)) {
                awsClient.deleteSqs(channel, message.receiptHandle());
            }
        }
        return results;
    }

    private List<EventRuntimeService.PublishResult> pollEmail(ChannelDefinition channel) {
        List<EventRuntimeService.PublishResult> results = new ArrayList<>();
        for (EmailTransport.EmailMessage message : emailTransport.fetch(channel)) {
            String body = message.body() == null ? "" : message.body().trim();
            EventRuntimeService.PublishResult result;
            if (body.startsWith("{")) {
                result = runtimeService.receiveExternalRaw(channel.effectiveTenant(),
                        channel, body, message.dedupId(), "email");
            } else {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("subject", message.subject());
                payload.put("body", message.body());
                payload.put("from", message.from());
                result = runtimeService.receiveExternalMap(channel.effectiveTenant(),
                        channel, payload, message.dedupId(), "email");
            }
            results.add(result);
        }
        return results;
    }

    @Override
    public void onFileMessage(ChannelDefinition channel, String body, String fileName) {
        runtimeService.receiveExternalRaw(channel.effectiveTenant(), channel, body,
                fileName, "camel-file");
    }

    @Override
    public void onSqlRow(ChannelDefinition channel, Map<String, Object> row) {
        String dedupColumn = channel.option("dedupColumn");
        String dedupKey = dedupColumn != null && row.get(dedupColumn) != null
                ? String.valueOf(row.get(dedupColumn)) : null;
        runtimeService.receiveExternalMap(channel.effectiveTenant(), channel, row,
                dedupKey, "camel-sql");
    }

    private void stopPoller(String tenant, String channelKey) {
        ScheduledFuture<?> future = pollers.remove(pollerKey(tenant, channelKey));
        if (future != null) {
            future.cancel(false);
        }
    }

    private String pollerKey(String tenant, String channelKey) {
        return tenant + "|" + channelKey;
    }

    private long pollIntervalMs(ChannelDefinition channel) {
        String value = channel.option("pollIntervalMs");
        return value == null ? DEFAULT_POLL_INTERVAL_MS
                : Math.max(50, Long.parseLong(value.trim()));
    }

    @PreDestroy
    void shutdown() {
        pollers.values().forEach(future -> future.cancel(false));
        scheduler.shutdownNow();
    }
}
