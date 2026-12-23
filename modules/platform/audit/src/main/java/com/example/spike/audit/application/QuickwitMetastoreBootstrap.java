package com.example.spike.audit.application;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import com.example.spike.audit.infrastructure.QuickwitProperties;

/**
 * Creates the Quickwit metastore role/database on the platform
 * PostgreSQL (RDS) so infra does not need a second provisioning
 * path. Runs async after startup with retries and never crashes the
 * app: until the database exists Quickwit crash-loops/retries on its
 * side and the relay backs off, then everything converges.
 *
 * <p>The Quickwit password comes only from the
 * {@code QUICKWIT_METASTORE_PASSWORD} environment variable (never a
 * property, never logged). Master credentials are the app datasource
 * ones; host/port are parsed from the datasource JDBC URL and the
 * connection goes to the {@code postgres} maintenance database.
 * Database/username are validated against a strict identifier regex
 * because CREATE ROLE/DATABASE cannot bind identifiers as parameters.
 */
@Component
public class QuickwitMetastoreBootstrap {

    private static final Logger LOG =
            LoggerFactory.getLogger(QuickwitMetastoreBootstrap.class);
    static final String PASSWORD_ENV = "QUICKWIT_METASTORE_PASSWORD";
    static final Pattern IDENTIFIER =
            Pattern.compile("^[a-z_][a-z0-9_]*$");
    private static final int MAX_ATTEMPTS = 6;
    private static final long RETRY_DELAY_MS = 5000;

    private final QuickwitProperties properties;
    private final String datasourceUrl;
    private final String datasourceUsername;
    private final String datasourcePassword;
    private final ExecutorService executor =
            Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable,
                        "quickwit-metastore-bootstrap");
                thread.setDaemon(true);
                return thread;
            });

    public QuickwitMetastoreBootstrap(
            QuickwitProperties properties,
            @Value("${spring.datasource.url:}") String datasourceUrl,
            @Value("${spring.datasource.username:}") String username,
            @Value("${spring.datasource.password:}") String password) {
        this.properties = properties;
        this.datasourceUrl = datasourceUrl;
        this.datasourceUsername = username;
        this.datasourcePassword = password;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (!properties.getMetastoreBootstrap().isEnabled()) {
            return;
        }
        executor.execute(this::runWithRetries);
    }

    private void runWithRetries() {
        String password = System.getenv(PASSWORD_ENV);
        if (password == null || password.isBlank()) {
            LOG.warn("Quickwit metastore bootstrap enabled but {} is not"
                    + " set; skipping", PASSWORD_ENV);
            return;
        }
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                bootstrap(password);
                LOG.info("Quickwit metastore database '{}' ready",
                        properties.getMetastoreBootstrap().getDatabase());
                return;
            } catch (Exception e) {
                LOG.warn("Quickwit metastore bootstrap attempt {}/{}"
                                + " failed: {}",
                        attempt, MAX_ATTEMPTS, e.getMessage());
                if (attempt < MAX_ATTEMPTS) {
                    sleep();
                }
            }
        }
        LOG.error("Quickwit metastore bootstrap gave up after {} attempts;"
                + " Quickwit will keep retrying until the database"
                + " exists", MAX_ATTEMPTS);
    }

    /** Idempotent: role + password sync, database, grant. */
    void bootstrap(String password) throws Exception {
        var config = properties.getMetastoreBootstrap();
        String database = config.getDatabase();
        String username = config.getUsername();
        if (!IDENTIFIER.matcher(database).matches()
                || !IDENTIFIER.matcher(username).matches()) {
            throw new IllegalArgumentException(
                    "Invalid metastore database/username identifier");
        }
        String maintenanceUrl = maintenanceJdbcUrl(datasourceUrl);
        try (Connection connection = DriverManager.getConnection(
                maintenanceUrl, datasourceUsername, datasourcePassword)) {
            ensureRole(connection, username, password);
            ensureDatabase(connection, database, username);
            try (Statement statement = connection.createStatement()) {
                statement.execute("grant all privileges on database "
                        + database + " to " + username);
            }
        }
    }

    private void ensureRole(Connection connection, String username,
                            String password) throws Exception {
        boolean exists;
        try (PreparedStatement query = connection.prepareStatement(
                "select 1 from pg_roles where rolname = ?")) {
            query.setString(1, username);
            try (ResultSet rs = query.executeQuery()) {
                exists = rs.next();
            }
        }
        // CREATE/ALTER ROLE cannot bind the password as a parameter;
        // single-quote doubling is the PostgreSQL literal escape.
        String literal = "'" + password.replace("'", "''") + "'";
        try (Statement statement = connection.createStatement()) {
            if (exists) {
                statement.execute("alter role " + username
                        + " with login password " + literal);
            } else {
                statement.execute("create role " + username
                        + " with login password " + literal);
            }
        }
    }

    private void ensureDatabase(Connection connection, String database,
                                String owner) throws Exception {
        boolean exists;
        try (PreparedStatement query = connection.prepareStatement(
                "select 1 from pg_database where datname = ?")) {
            query.setString(1, database);
            try (ResultSet rs = query.executeQuery()) {
                exists = rs.next();
            }
        }
        if (!exists) {
            try (Statement statement = connection.createStatement()) {
                // RDS master is not a superuser: CREATE DATABASE with
                // another owner needs membership in that role first.
                statement.execute("grant " + owner + " to current_user");
                statement.execute("create database " + database
                        + " owner " + owner);
                statement.execute("revoke " + owner
                        + " from current_user");
            }
        }
    }

    /**
     * jdbc:postgresql://host[:port]/db[?params] -&gt; same host/port,
     * maintenance database "postgres", params dropped.
     */
    static String maintenanceJdbcUrl(String jdbcUrl) {
        String prefix = "jdbc:postgresql://";
        if (jdbcUrl == null || !jdbcUrl.startsWith(prefix)) {
            throw new IllegalArgumentException(
                    "Metastore bootstrap needs a PostgreSQL datasource");
        }
        String rest = jdbcUrl.substring(prefix.length());
        int slash = rest.indexOf('/');
        String hostPort = slash < 0 ? rest : rest.substring(0, slash);
        if (hostPort.isBlank() || hostPort.contains("@")) {
            throw new IllegalArgumentException(
                    "Cannot parse host/port from datasource URL");
        }
        // RDS parameter group forces SSL; keep sslmode on the
        // maintenance connection too.
        return prefix + hostPort + "/postgres?sslmode=require";
    }

    private void sleep() {
        try {
            Thread.sleep(RETRY_DELAY_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
