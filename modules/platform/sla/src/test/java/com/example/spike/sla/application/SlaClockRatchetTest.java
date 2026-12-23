package com.example.spike.sla.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * S3 fake-clock ratchet (design §6.4, adversarial §5.3): direct
 * wall-clock reads in SLA main sources may only shrink.
 *
 * <p>Baseline before S3: 58 {@code Instant.now()} + 1
 * {@code new Date()} = 59 code sites (a raw grep says 60: one hit
 * is a javadoc mention, which this test strips before counting).
 * S3 migrated the two hot-path services
 * ({@code MlClockService} 16, {@code SlaRuntimeService} 8) onto the
 * injected {@code slaClock} bean, leaving a ceiling of 35. The
 * remainder is known carry-over (operationaltimeout, engine
 * listeners, read-path services, entity field initializers — JPA
 * entities cannot inject a Clock, so those move only when a
 * service sets the stamp explicitly). Lower {@link #CEILING} in
 * the same change that migrates more call sites; never raise it.
 *
 * <p>Two hard rules on top of the ceiling: the migrated services
 * stay at exactly zero, and {@code Clock.system*} appears only in
 * {@link SlaClockConfig} (a second system clock or a static holder
 * would silently bypass test wiring).
 */
class SlaClockRatchetTest {

    /** Module-wide direct wall-clock reads allowed. Only decreases. */
    private static final int CEILING = 35;

    private static final List<Pattern> FORBIDDEN = List.of(
            Pattern.compile("Instant\\.now\\(\\s*\\)"),
            Pattern.compile("LocalDateTime\\.now\\(\\s*\\)"),
            Pattern.compile("LocalDate\\.now\\(\\s*\\)"),
            Pattern.compile("OffsetDateTime\\.now\\(\\s*\\)"),
            Pattern.compile("ZonedDateTime\\.now\\(\\s*\\)"),
            Pattern.compile("new\\s+Date\\(\\s*\\)"),
            Pattern.compile("System\\.currentTimeMillis\\(\\s*\\)"));

    private static final List<String> MIGRATED_FILES = List.of(
            "com/example/spike/sla/multilevel/application/MlClockService.java",
            "com/example/spike/sla/application/SlaRuntimeService.java");

    private static final String CLOCK_CONFIG =
            "com/example/spike/sla/application/SlaClockConfig.java";

    private static final Pattern SYSTEM_CLOCK =
            Pattern.compile("Clock\\.system(UTC|DefaultZone|Zone)\\s*\\(");

    @Test
    void migratedHotPathServicesHaveNoDirectWallClockReads() throws IOException {
        Path main = mainSources();
        for (String migrated : MIGRATED_FILES) {
            Path file = main.resolve(migrated);
            assertThat(file).exists();
            assertThat(countForbidden(stripComments(Files.readString(file))))
                    .as("%s must read time only through the injected "
                            + "slaClock bean", migrated)
                    .isZero();
        }
    }

    @Test
    void moduleWideDirectWallClockReadsOnlyShrink() throws IOException {
        Path main = mainSources();
        int total = 0;
        List<String> offenders = new ArrayList<>();
        for (Path file : javaFiles(main)) {
            int count = countForbidden(stripComments(Files.readString(file)));
            if (count > 0) {
                offenders.add(main.relativize(file) + "=" + count);
                total += count;
            }
        }
        assertThat(total)
                .as("direct wall-clock reads in sla main %s exceed the "
                        + "S3 ceiling %d; inject the slaClock bean "
                        + "instead of adding a new one", offenders, CEILING)
                .isLessThanOrEqualTo(CEILING);
    }

    @Test
    void systemClockLivesOnlyInSlaClockConfig() throws IOException {
        Path main = mainSources();
        for (Path file : javaFiles(main)) {
            String relative = main.relativize(file).toString()
                    .replace('\\', '/');
            if (CLOCK_CONFIG.equals(relative)) {
                continue;
            }
            assertThat(SYSTEM_CLOCK.matcher(stripComments(Files.readString(file))).find())
                    .as("%s must not create its own system clock; "
                            + "inject the slaClock bean", relative)
                    .isFalse();
        }
    }

    private static int countForbidden(String source) {
        int total = 0;
        for (Pattern pattern : FORBIDDEN) {
            total += (int) pattern.matcher(source).results().count();
        }
        return total;
    }

    /**
     * Removes line/block comments (string, char and text-block
     * literals are kept intact) so a javadoc mention of a forbidden
     * call neither counts against the ceiling nor can hide one.
     */
    private static String stripComments(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            char next = i + 1 < source.length() ? source.charAt(i + 1) : '\0';
            if (c == '/' && next == '/') {
                while (i < source.length() && source.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && next == '*') {
                i += 2;
                while (i + 1 < source.length()
                        && !(source.charAt(i) == '*'
                                && source.charAt(i + 1) == '/')) {
                    if (source.charAt(i) == '\n') {
                        out.append('\n');
                    }
                    i++;
                }
                i = Math.min(i + 2, source.length());
            } else if (c == '"' && source.startsWith("\"\"\"", i)) {
                int end = source.indexOf("\"\"\"", i + 3);
                end = end < 0 ? source.length() : end + 3;
                out.append(source, i, end);
                i = end;
            } else if (c == '"' || c == '\'') {
                int j = i + 1;
                while (j < source.length() && source.charAt(j) != c) {
                    j += source.charAt(j) == '\\' ? 2 : 1;
                }
                j = Math.min(j + 1, source.length());
                out.append(source, i, j);
                i = j;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static List<Path> javaFiles(Path main) throws IOException {
        try (Stream<Path> walk = Files.walk(main)) {
            return walk.filter(p -> p.toString().endsWith(".java"))
                    .sorted()
                    .toList();
        }
    }

    /**
     * Surefire runs with the module basedir as working directory;
     * also accept being launched from the repository root. Failing
     * to find the sources is a test failure, never a silent pass.
     */
    private static Path mainSources() {
        Path fromModule = Path.of("src/main/java");
        if (Files.isDirectory(fromModule)) {
            return fromModule;
        }
        Path fromRoot = Path.of(
                "modules/platform/sla/src/main/java");
        if (Files.isDirectory(fromRoot)) {
            return fromRoot;
        }
        return fail("cannot locate sla main sources from working "
                + "directory " + Path.of("").toAbsolutePath());
    }
}
