package com.example.spike.report.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fat-jar expression-compiler classpath: nested Jasper/chart/ZXing
 * jars and the report domain classes must be extracted for javac,
 * unrelated nested jars must not be.
 */
class JasperReportRendererClasspathTest {

    @Test
    void extractsCompilerJarsAndDomainClasses(@TempDir Path temp) throws Exception {
        Path fatJar = temp.resolve("app.jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(fatJar))) {
            for (String entry : new String[]{
                    "BOOT-INF/lib/jasperreports-7.1.1.jar",
                    "BOOT-INF/lib/jasperreports-charts-7.1.1.jar",
                    "BOOT-INF/lib/jfreechart-1.5.6.jar",
                    "BOOT-INF/lib/core-3.5.3.jar",
                    "BOOT-INF/lib/spring-core-7.0.0.jar",
                    "BOOT-INF/lib/spike-report-0.1.0-SNAPSHOT.jar",
                    "BOOT-INF/classes/com/example/spike/report/domain/ReportMath.class",
                    "BOOT-INF/classes/com/example/spike/report/domain/ReportBarcodeRenderer.class",
                    "BOOT-INF/classes/com/example/other/Unrelated.class"}) {
                jar.putNextEntry(new JarEntry(entry));
                jar.write(new byte[]{1, 2, 3});
                jar.closeEntry();
            }
        }
        String classpath = JasperReportRenderer.extractBootClasspath(fatJar);
        for (String expected : new String[]{
                "jasperreports-7.1.1.jar", "jasperreports-charts-7.1.1.jar",
                "jfreechart-1.5.6.jar", "core-3.5.3.jar",
                "spike-report-0.1.0-SNAPSHOT.jar", "classes"}) {
            assertTrue(classpath.contains(expected),
                    expected + " missing from " + classpath);
        }
        assertTrue(!classpath.contains("spring-core"),
                "unrelated jars stay nested: " + classpath);
        String classesDir = classpath.split(File.pathSeparator)[5];
        assertTrue(Files.exists(Path.of(classesDir,
                "com/example/spike/report/domain/ReportMath.class")));
        assertTrue(Files.exists(Path.of(classesDir,
                "com/example/spike/report/domain/ReportBarcodeRenderer.class")));
    }
}
