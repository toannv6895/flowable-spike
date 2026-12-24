package com.example.spike.governance.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.Set;

/**
 * One-shot git askpass channel for an https credential resolved
 * through the bound secret port (design 2026-12-24 §4.2).
 *
 * <p>The token never enters a URL, git argv, a log line, the
 * repo config or the askpass script itself: the script is a
 * fixed template in a private temp directory (0700) that echoes
 * the token from the git child's environment <em>only</em> when
 * the prompt names the expected host and repo path (git is run
 * with {@code credential.useHttpPath=true}, so the prompt
 * carries both). A prompt for any other host — a redirect, a
 * rewritten remote — gets an empty answer and the operation
 * fails without the credential leaving the process. Username is
 * the fixed token-auth name {@code x-access-token}. The temp
 * directory is deleted when the git call ends, including on
 * error/timeout (caller uses try-with-resources).
 *
 * <p>Named residual: the token is in the git child's
 * environment for one operation, readable via
 * {@code /proc/<pid>/environ} by the same uid — the same
 * exposure class as every env-based credential helper, strictly
 * narrower than a token-bearing URL.
 */
final class GitAskpass implements AutoCloseable {

    static final String USERNAME = "x-access-token";
    static final String TOKEN_ENV = "SPIKE_GIT_TOKEN";
    static final String HOST_ENV = "SPIKE_GIT_HOST";
    static final String PATH_ENV = "SPIKE_GIT_PATH";
    static final int MAX_TOKEN_LENGTH = 8192;

    private static final String SCRIPT = """
            #!/bin/sh
            case "$1" in
              *"://$SPIKE_GIT_HOST/"*|*"://$SPIKE_GIT_HOST:"*|*"@$SPIKE_GIT_HOST/"*|*"@$SPIKE_GIT_HOST:"*)
                case "$1" in
                  *"$SPIKE_GIT_PATH"*)
                    case "$1" in
                      *sername*) printf '%s' 'x-access-token' ;;
                      *) printf '%s' "$SPIKE_GIT_TOKEN" ;;
                    esac
                    ;;
                  *) printf '' ;;
                esac
                ;;
              *) printf '' ;;
            esac
            """;

    private final Path dir;
    private final Path script;
    private final String token;
    private final String host;
    private final String path;

    private GitAskpass(Path dir, Path script, String token,
                       String host, String path) {
        this.dir = dir;
        this.script = script;
        this.token = token;
        this.host = host;
        this.path = path;
    }

    /**
     * Create the askpass script under {@code baseDir} bound to
     * one host + repo path. Fails closed on a blank, oversized
     * or control-character token/host/path.
     */
    static GitAskpass create(Path baseDir, String token,
                             String host, String path)
            throws IOException {
        if (!isUsableCredential(token)
                || token.length() > MAX_TOKEN_LENGTH
                || host == null || host.isBlank()
                || host.chars().anyMatch(
                        c -> c <= ' ' || c == 0x7f || c == '/'
                                || c == '@')
                || path == null || !path.startsWith("/")
                || path.chars().anyMatch(
                        c -> c <= ' ' || c == 0x7f)) {
            throw new IOException(
                    "git credential is missing or malformed");
        }
        Files.createDirectories(baseDir);
        Path dir = Files.createTempDirectory(baseDir, "askpass-");
        restrict(dir);
        Path script = dir.resolve("askpass.sh");
        Files.writeString(script, SCRIPT, StandardCharsets.UTF_8);
        restrict(script);
        return new GitAskpass(dir, script, token, host, path);
    }

    static boolean isUsableCredential(String value) {
        return value != null && !value.isBlank()
                && value.chars().noneMatch(
                        c -> c <= ' ' || c == 0x7f);
    }

    /** Environment for exactly one git child process. */
    Map<String, String> environment() {
        return Map.of(
                "GIT_ASKPASS", script.toString(),
                "GIT_TERMINAL_PROMPT", "0",
                TOKEN_ENV, token,
                HOST_ENV, host,
                PATH_ENV, path);
    }

    /** Remove the exact token value from any git output text. */
    String scrub(String text) {
        return text == null ? null : text.replace(token, "***");
    }

    @Override
    public void close() {
        try {
            Files.deleteIfExists(script);
            Files.deleteIfExists(dir);
        } catch (IOException ignored) {
            // Best effort: the script holds no credential, and
            // the token dies with the git child's environment.
        }
    }

    private static void restrict(Path path) {
        try {
            Set<PosixFilePermission> set =
                    PosixFilePermissions.fromString("rwx------");
            Files.setPosixFilePermissions(path, set);
        } catch (UnsupportedOperationException | IOException e) {
            path.toFile().setReadable(false, false);
            path.toFile().setReadable(true, true);
            path.toFile().setWritable(true, true);
            path.toFile().setExecutable(true, true);
        }
    }
}
