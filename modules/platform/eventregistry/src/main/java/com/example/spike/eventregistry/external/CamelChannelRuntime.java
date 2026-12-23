package com.example.spike.eventregistry.external;

import java.io.File;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.sql.DataSource;

import com.example.spike.eventregistry.application.EventSecretResolver;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.secrets.api.SecretContext;
import jakarta.annotation.PreDestroy;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;

/**
 * Apache Camel subset for EVT-07: File and SQL components run for real on a
 * shared {@link DefaultCamelContext}; FTP/SFTP/Azure Service Bus are
 * config-only in this subset (validator + editor accept them, deploy stays
 * CONFIG_ONLY, send/test-connection report BLOCKED — no fake runtime).
 *
 * <p>Inbound File route polls the destination directory (options:
 * pollIntervalMs, noop, includePattern); inbound SQL route polls
 * options.sqlQuery against options.jdbcUrl (options: jdbcUsername,
 * jdbcPasswordSecretRef secret://, onConsume statement to mark rows).
 * Outbound File writes one file per event (options.fileName template with
 * {eventKey}/{channelKey}/{timestamp}); outbound SQL executes
 * options.sqlStatement with named parameters :#field from the payload plus
 * :#payloadJson/:eventKey/:channelKey.
 */
@Component
public class CamelChannelRuntime {

    private static final Logger LOG = LoggerFactory.getLogger(CamelChannelRuntime.class);

    /** Callback for inbound Camel messages, wired by the poll service. */
    public interface InboundHandler {
        void onFileMessage(ChannelDefinition channel, String body, String fileName);

        void onSqlRow(ChannelDefinition channel, Map<String, Object> row);
    }

    private final EventSecretResolver secretResolver;
    private final Map<String, DataSource> dataSources = new ConcurrentHashMap<>();
    private volatile CamelContext camelContext;
    private volatile InboundHandler inboundHandler;

    public CamelChannelRuntime(EventSecretResolver secretResolver) {
        this.secretResolver = secretResolver;
    }

    public void setInboundHandler(InboundHandler inboundHandler) {
        this.inboundHandler = inboundHandler;
    }

    public boolean isConfigOnly(ChannelDefinition channel) {
        return ChannelTypes.CAMEL_CONFIG_ONLY_COMPONENTS
                .contains(channel.option("component"));
    }

    /** Starts (or replaces) the inbound route for a deployed channel. */
    public synchronized void startInbound(ChannelDefinition channel) {
        stopInbound(channel.effectiveTenant(), channel.key());
        String routeId = routeId(channel.effectiveTenant(), channel.key());
        try {
            CamelContext context = context();
            if (ChannelTypes.CAMEL_FILE.equals(channel.option("component"))) {
                String uri = fileUri(channel, true);
                context.addRoutes(new RouteBuilder() {
                    @Override
                    public void configure() {
                        from(uri).routeId(routeId).process(exchange -> {
                            String body = exchange.getMessage().getBody(String.class);
                            String fileName = exchange.getMessage()
                                    .getHeader(Exchange.FILE_NAME, String.class);
                            InboundHandler handler = inboundHandler;
                            if (handler != null && body != null) {
                                handler.onFileMessage(channel, body, fileName);
                            }
                        });
                    }
                });
            } else if (ChannelTypes.CAMEL_SQL.equals(channel.option("component"))) {
                String uri = sqlUri(channel, channel.option("sqlQuery"), true);
                context.addRoutes(new RouteBuilder() {
                    @Override
                    public void configure() {
                        from(uri).routeId(routeId).process(exchange -> {
                            InboundHandler handler = inboundHandler;
                            if (handler == null) {
                                return;
                            }
                            Object body = exchange.getMessage().getBody();
                            if (body instanceof List<?> rows) {
                                for (Object row : rows) {
                                    if (row instanceof Map<?, ?> map) {
                                        handler.onSqlRow(channel, stringKeyMap(map));
                                    }
                                }
                            } else if (body instanceof Map<?, ?> map) {
                                handler.onSqlRow(channel, stringKeyMap(map));
                            }
                        });
                    }
                });
            } else {
                return; // config-only component: no route, honestly
            }
            LOG.info("Camel inbound route {} started ({})", routeId,
                    channel.option("component"));
        } catch (Exception e) {
            throw new IllegalStateException("Camel inbound route for channel "
                    + channel.key() + " failed to start: " + e.getMessage(), e);
        }
    }

    public synchronized void stopInbound(String tenant, String channelKey) {
        CamelContext context = camelContext;
        if (context == null) {
            return;
        }
        try {
            context.getRouteController().stopRoute(routeId(tenant, channelKey));
            context.removeRoute(routeId(tenant, channelKey));
        } catch (Exception e) {
            LOG.debug("Camel route {} not running: {}", routeId(tenant, channelKey),
                    e.getMessage());
        }
    }

    /** Outbound File write / SQL insert; returns a detail string for audit. */
    public String sendOutbound(ChannelDefinition channel, String eventKey, String body,
                               Map<String, Object> payload) {
        try {
            ProducerTemplate template = context().createProducerTemplate();
            if (ChannelTypes.CAMEL_FILE.equals(channel.option("component"))) {
                String fileName = fileName(channel, eventKey);
                template.sendBodyAndHeader(fileUri(channel, false), body,
                        Exchange.FILE_NAME, fileName);
                return "Camel file written: "
                        + new File(channel.destination(), fileName).getPath();
            }
            if (ChannelTypes.CAMEL_SQL.equals(channel.option("component"))) {
                Map<String, Object> headers = new java.util.LinkedHashMap<>(payload);
                headers.put("payloadJson", body);
                headers.put("eventKey", eventKey);
                headers.put("channelKey", channel.key());
                headers.put("tenantId", channel.effectiveTenant());
                Object result = template.requestBodyAndHeaders(
                        sqlUri(channel, channel.option("sqlStatement"), false),
                        null, headers);
                return "Camel SQL executed on " + channel.destination()
                        + " (result=" + result + ")";
            }
            throw new IllegalStateException("Camel component "
                    + channel.option("component") + " is config-only in this subset");
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Camel send failed: " + e.getMessage(), e);
        }
    }

    /** Real test: file directory exists/creatable, SQL connection valid. */
    public String testConnection(ChannelDefinition channel) {
        if (ChannelTypes.CAMEL_FILE.equals(channel.option("component"))) {
            File dir = new File(channel.destination());
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IllegalStateException(
                        "Camel file directory cannot be created: " + dir.getPath());
            }
            if (!dir.isDirectory() || !dir.canWrite()) {
                throw new IllegalStateException(
                        "Camel file directory is not a writable directory: " + dir.getPath());
            }
            return "Camel file directory writable: " + dir.getPath();
        }
        if (ChannelTypes.CAMEL_SQL.equals(channel.option("component"))) {
            try (Connection connection = dataSource(channel).getConnection()) {
                if (!connection.isValid(5)) {
                    throw new IllegalStateException("JDBC connection is not valid");
                }
                return "Camel SQL JDBC connected: " + channel.option("jdbcUrl");
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException(
                        "Camel SQL JDBC failed: " + e.getMessage(), e);
            }
        }
        throw new IllegalStateException("Camel component "
                + channel.option("component") + " is config-only in this subset");
    }

    private CamelContext context() throws Exception {
        CamelContext context = camelContext;
        if (context == null) {
            synchronized (this) {
                if (camelContext == null) {
                    camelContext = new DefaultCamelContext();
                    camelContext.start();
                }
                context = camelContext;
            }
        }
        return context;
    }

    private String fileUri(ChannelDefinition channel, boolean inbound) {
        StringBuilder uri = new StringBuilder("file:").append(channel.destination());
        if (inbound) {
            uri.append("?delay=").append(intOption(channel, "pollIntervalMs", 5000))
                    .append("&noop=").append(booleanOption(channel, "noop", false))
                    .append("&readLock=none&sortBy=file:name");
            String include = channel.option("includePattern");
            if (include != null) {
                uri.append("&include=").append(include);
            }
        }
        return uri.toString();
    }

    private String sqlUri(ChannelDefinition channel, String sql, boolean inbound) {
        StringBuilder uri = new StringBuilder("sql:").append(sql)
                .append("?dataSource=#").append(dataSourceName(channel));
        if (inbound) {
            uri.append("&delay=").append(intOption(channel, "pollIntervalMs", 5000));
            String onConsume = channel.option("onConsume");
            if (onConsume != null) {
                uri.append("&onConsume=").append(onConsume);
            }
        }
        return uri.toString();
    }

    private String dataSourceName(ChannelDefinition channel) {
        String name = "ds-" + channel.effectiveTenant() + "-" + channel.key();
        DataSource dataSource = dataSource(channel);
        try {
            // Bind on every use: testConnection may have created the
            // DataSource before any route/endpoint resolved #name.
            context().getRegistry().bind(name, dataSource);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Cannot bind Camel DataSource: " + e.getMessage(), e);
        }
        return name;
    }

    private DataSource dataSource(ChannelDefinition channel) {
        return dataSources.computeIfAbsent(
                "ds-" + channel.effectiveTenant() + "-" + channel.key(),
                key -> createDataSource(channel));
    }

    private DataSource createDataSource(ChannelDefinition channel) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setUrl(channel.option("jdbcUrl"));
        if (channel.option("jdbcUsername") != null) {
            dataSource.setUsername(channel.option("jdbcUsername"));
        }
        String ref = channel.option("jdbcPasswordSecretRef");
        if (ref != null) {
            String value = secretResolver.resolve(
                    SecretContext.tenant(channel.effectiveTenant(),
                            SecretContext.Purpose.CHANNEL_EXTERNAL,
                            SecretContext.Destination.fromUrl(
                                    channel.option("jdbcUrl"))), ref);
            if (value == null) {
                throw new IllegalStateException(
                        "JDBC password secret cannot be resolved "
                                + "for the requested scope");
            }
            dataSource.setPassword(value);
        }
        return dataSource;
    }

    private String fileName(ChannelDefinition channel, String eventKey) {
        String template = channel.option("fileName");
        if (template == null) {
            template = "{eventKey}-{timestamp}.json";
        }
        return template.replace("{eventKey}", eventKey)
                .replace("{channelKey}", channel.key())
                .replace("{timestamp}", String.valueOf(Instant.now().toEpochMilli()));
    }

    private Map<String, Object> stringKeyMap(Map<?, ?> map) {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        map.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    private String routeId(String tenant, String channelKey) {
        return "channel-" + tenant + "-" + channelKey;
    }

    private int intOption(ChannelDefinition channel, String name, int fallback) {
        String value = channel.option(name);
        return value == null ? fallback : Integer.parseInt(value.trim());
    }

    private boolean booleanOption(ChannelDefinition channel, String name, boolean fallback) {
        String value = channel.option(name);
        return value == null ? fallback : Boolean.parseBoolean(value.trim());
    }

    @PreDestroy
    synchronized void stopContext() {
        if (camelContext != null) {
            try {
                camelContext.stop();
            } catch (Exception e) {
                LOG.warn("Camel context stop failed: {}", e.getMessage());
            }
            camelContext = null;
        }
    }
}
