package com.example.spike.audit.infrastructure;

import java.time.Instant;
import java.util.Map;

import com.example.spike.audit.application.AppLogCaptureService;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.AppenderBase;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Logback appender feeding {@link AppLogCaptureService}. Attached
 * programmatically to the root logger at startup only when capture
 * is active (Quickwit on + app-logs enabled), so there is no
 * logback.xml to keep in sync and turning capture off is pure
 * config. Append only offers into the bounded buffer — it never
 * does IO on the logging thread. Loggers from this package are
 * skipped so ingest-failure warnings cannot feed back into capture.
 */
@Component
public class AppLogAppender extends AppenderBase<ILoggingEvent> {

    // Loggers of the former platform.audit.quickwit classes (step 6a
    // moved them into audit.application/infrastructure): exactly the
    // set the old package prefix skipped, so ingest-failure warnings
    // still cannot feed back into capture and no other audit logger
    // (e.g. UnifiedAuditService) is newly skipped.
    static final java.util.Set<String> SELF_LOGGERS = java.util.Set.of(
            "com.example.spike.audit.application.AuditSearchService",
            "com.example.spike.audit.application.AppLogSearchService",
            "com.example.spike.audit.application.AppLogCaptureService",
            "com.example.spike.audit.application.AuditOutboxRelay",
            "com.example.spike.audit.application.QuickwitClient",
            "com.example.spike.audit.application.QuickwitMetastoreBootstrap",
            "com.example.spike.audit.infrastructure.AppLogAppender");

    private final AppLogCaptureService capture;
    private ch.qos.logback.classic.Logger root;

    public AppLogAppender(AppLogCaptureService capture) {
        this.capture = capture;
        setName("app-log-projection");
    }

    @PostConstruct
    void attach() {
        if (!capture.captureActive()) {
            return;
        }
        if (LoggerFactory.getILoggerFactory()
                instanceof ch.qos.logback.classic.LoggerContext context) {
            setContext(context);
            start();
            root = context.getLogger(
                    ch.qos.logback.classic.Logger.ROOT_LOGGER_NAME);
            root.addAppender(this);
        }
    }

    @PreDestroy
    void detach() {
        if (root != null) {
            root.detachAppender(this);
        }
        stop();
        // Best-effort final flush so shutdown does not lose the tail.
        capture.flush();
    }

    @Override
    protected void append(ILoggingEvent event) {
        if (event.getLoggerName() != null
                && SELF_LOGGERS.stream().anyMatch(
                        event.getLoggerName()::startsWith)) {
            return;
        }
        Map<String, String> mdc = event.getMDCPropertyMap();
        capture.offer(new AppLogCaptureService.AppLogEvent(
                Instant.ofEpochMilli(event.getTimeStamp()),
                event.getLevel() == null ? null
                        : event.getLevel().toString(),
                event.getLoggerName(),
                message(event),
                event.getThreadName(),
                mdc == null ? null
                        : mdc.get(QuickwitConstants.MDC_TENANT),
                mdc == null ? null
                        : mdc.get(QuickwitConstants.MDC_CORRELATION)));
    }

    private static String message(ILoggingEvent event) {
        String message = event.getFormattedMessage();
        IThrowableProxy throwable = event.getThrowableProxy();
        if (throwable != null) {
            message = (message == null ? "" : message + " | ")
                    + throwable.getClassName() + ": "
                    + throwable.getMessage();
        }
        return message;
    }
}
