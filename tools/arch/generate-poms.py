#!/usr/bin/env python3
"""Generate Maven poms for the step-8 multi-module layout (step8-design.md).

Scans the source tree (old single-module layout ``src/`` or new layout
``modules/<tier>/<module>`` + ``app``), derives

* internal dependencies = exact cross-module import/FQCN edges
  (182 edges after step 8a, plus kernel edges), and
* external dependencies = import prefixes mapped through
  ``tools/arch/import-artifact.tsv`` (longest prefix wins, fail-closed on
  an unmapped prefix),

then writes the review staging set under ``tools/arch/staging-poms/``
(root pom + app pom + one pom per module). ``--place`` copies the staging
poms to their real locations; ``--check`` verifies placed == staging.
Test classification follows step8-design.md section 5 and is printed for
review; the move itself is done by the integrator, not this script.
"""
import collections
import pathlib
import re
import shutil
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]


def discover_tiers():
    """Module -> tier from the root pom <modules> (step 8c).

    The root pom is the single source of truth for the module list
    (step8-design.md section 6); a module added by tools/arch/new-module
    must survive regeneration. The hard-coded map below is only the
    fallback for the pre-8b single-module layout, whose root pom has no
    modules/<tier>/<name> entries yet.
    """
    root_pom = ROOT / "pom.xml"
    if root_pom.exists():
        found = {}
        for entry in re.findall(r"<module>([^<]+)</module>",
                                root_pom.read_text(encoding="utf-8")):
            match = re.fullmatch(
                r"modules/(kernel|core|platform|surface)/([a-z]+)",
                entry.strip())
            if match:
                found[match.group(2)] = match.group(1)
        if found:
            return found
    tiers = {}
    for tier, names in {
        "kernel": "kernel",
        "core": "bpmn cmmn dmn engineshared",
        "platform": ("action assignment audit comments content dashboard "
                     "datadictionary dataobject decisionservice "
                     "eventregistry form history identity masterdata "
                     "notification org page query search secrets security "
                     "serviceregistry sla web"),
        "surface": ("businessapimodel design governance hub inspect "
                    "testmodel usermodel work workspaceapp"),
    }.items():
        for name in names.split():
            tiers[name] = tier
    return tiers


TIER = discover_tiers()
MODULES = sorted(TIER)

# Versions pinned in the root dependencyManagement. Everything else is
# managed by the Spring Boot parent (spring-*, jackson tools, kafka,
# artemis, hibernate, logback, slf4j, nimbus, jakarta.annotation/jms,
# tomcat-embed-core, testcontainers, groovy, h2, postgresql, flyway).
VERSIONS = {
    "jakarta.mail:jakarta.mail-api": "2.1.5",
    "org.eclipse.angus:angus-mail": "2.0.5",
    "com.fasterxml.jackson.core:jackson-annotations": "2.21",
    "com.fasterxml.jackson.core:jackson-databind": "2.21.8",
    "org.mybatis:mybatis": "3.5.19",
    # Not directly managed by the Boot parent; version properties are.
    "org.hibernate:hibernate-core": "${hibernate.version}",
    "com.nimbusds:nimbus-jose-jwt": "10.4",
    "com.github.librepdf:openpdf": "1.3.43",
    "com.google.zxing:core": "3.5.3",
    "org.jfree:jfreechart": "${jfreechart.version}",
    "org.mnode.ical4j:ical4j": "${ical4j.version}",
}
# L55: transitive-only artifacts pinned to fixed releases. They are
# never imported directly, so they never enter all_external; root
# dependencyManagement must still carry them or the vulnerable
# transitive version wins. Removal condition: the direct parent
# (spring-rabbit/kafka-clients/qpid/artemis) ships >= these versions
# and ci/maven-vuln-gate.py stays green without the pin.
FORCED_MANAGED = {
    "com.rabbitmq:amqp-client": "5.37.0",
    "at.yawk.lz4:lz4-java": "1.11.4",
    "org.xerial.snappy:snappy-java": "1.1.10.9",
    "org.bouncycastle:bcprov-jdk18on": "1.85",
    "org.bouncycastle:bcpkix-jdk18on": "1.85",
    "com.google.guava:guava": "33.8.0-jre",
    "org.apache.commons:commons-configuration2": "2.15.0",
    # Artemis >=2.50 BOM no longer manages these artifacts, so the
    # artemis.version property cannot be raised; pin the coherent
    # set instead; groupId moved to org.apache.artemis at
    # 2.50 and CVE-2026-27446 is fixed in 2.52.0 (test scope).
    "org.apache.activemq:artemis-commons": "2.52.0",
    "org.apache.artemis:artemis-commons": "2.52.0",
    "org.apache.activemq:artemis-core-client": "2.52.0",
    "org.apache.artemis:artemis-core-client": "2.52.0",
    "org.apache.activemq:artemis-jakarta-client": "2.52.0",
    "org.apache.artemis:artemis-jakarta-client": "2.52.0",
    "org.apache.activemq:artemis-jdbc-store": "2.52.0",
    "org.apache.artemis:artemis-jdbc-store": "2.52.0",
    "org.apache.activemq:artemis-jms-client": "2.52.0",
    "org.apache.artemis:artemis-jms-client": "2.52.0",
    "org.apache.activemq:artemis-jms-server": "2.52.0",
    "org.apache.artemis:artemis-jms-server": "2.52.0",
    "org.apache.activemq:artemis-journal": "2.52.0",
    "org.apache.artemis:artemis-journal": "2.52.0",
    "org.apache.activemq:artemis-lockmanager-api": "2.52.0",
    "org.apache.artemis:artemis-lockmanager-api": "2.52.0",
    "org.apache.activemq:artemis-selector": "2.52.0",
    "org.apache.artemis:artemis-selector": "2.52.0",
    "org.apache.activemq:artemis-server": "2.52.0",
    "org.apache.artemis:artemis-server": "2.52.0",
    "org.apache.activemq:artemis-service-extensions": "2.52.0",
    "org.apache.artemis:artemis-service-extensions": "2.52.0",
}
VERSION_PREFIXES = [
    ("org.flowable:", "${flowable.version}"),
    ("software.amazon.awssdk:", "${aws-sdk.version}"),
    ("org.apache.camel:", "${camel.version}"),
    ("org.apache.poi:", "${poi.version}"),
    ("org.apache.pdfbox:", "${pdfbox.version}"),
    ("net.sf.jasperreports:", "${jasperreports.version}"),
    ("org.apache.qpid:", "9.2.0"),
]
# AWS service artifacts keep the original pom's HTTP-client exclusions.
AWS_EXCLUSIONS = {
    "software.amazon.awssdk:s3", "software.amazon.awssdk:sqs",
    "software.amazon.awssdk:sns",
    "software.amazon.awssdk:cognitoidentityprovider",
}
# Declared but not directly imported (runtime adapters / assembly).
MODULE_FIXED = {
    # Configurer interfaces in flowable-spring-boot-autoconfigure expose
    # org.flowable.spring.* types in their signatures (compile needs it).
    "history": ["org.flowable:flowable-spring"],
    "sla": ["org.flowable:flowable-spring"],
    "eventregistry": ["org.apache.camel:camel-core-languages",
                      "org.apache.camel:camel-file",
                      "org.apache.camel:camel-sql"],
    # JasperReports runtime packs: fonts (DejaVu) + stock OpenPDF
    # for the PDF exporter; neither is imported directly.
    "report": ["net.sf.jasperreports:jasperreports-fonts",
               "com.github.librepdf:openpdf"],
}
APP_RUNTIME = [
    ("org.springframework.boot:spring-boot-starter", None),
    ("org.flowable:flowable-spring-boot-starter", None),
    ("org.springframework.boot:spring-boot-starter-web", None),
    ("org.apache.groovy:groovy", "runtime"),
    ("org.apache.groovy:groovy-jsr223", "runtime"),
    ("com.h2database:h2", "runtime"),
    ("org.postgresql:postgresql", "runtime"),
    ("org.springframework.boot:spring-boot-starter-flyway", None),
    ("org.flywaydb:flyway-database-postgresql", None),
    # Flyway core needs Jackson 2 ObjectMapper at runtime; a test-scope
    # declaration here would shadow its transitive compile dependency
    # (nearest definition) and prod/postgres would fail to boot.
    ("com.fasterxml.jackson.core:jackson-databind", None),
    ("org.springframework.boot:spring-boot-starter-actuator", None),
    # Observability assembly: Micrometer Tracing + OTel OTLP
    # exporter (export off by default) and the Prometheus scrape
    # registry; both auto-configured, no direct imports in app.
    ("org.springframework.boot:spring-boot-starter-opentelemetry", None),
    ("io.micrometer:micrometer-registry-prometheus", "runtime"),
    ("org.eclipse.angus:angus-mail", "runtime"),
    ("software.amazon.awssdk:url-connection-client", None),
]
APP_TEST = [
    "org.springframework.boot:spring-boot-starter-test",
    "org.springframework.security:spring-security-test",
    "org.springframework.kafka:spring-kafka-test",
    "org.apache.activemq:artemis-jms-server",
    "org.testcontainers:testcontainers-junit-jupiter",
    "org.testcontainers:testcontainers-rabbitmq",
    "org.apache.qpid:qpid-broker-core",
    "org.apache.qpid:qpid-broker-plugins-amqp-0-8-protocol",
    "org.apache.qpid:qpid-broker-plugins-memory-store",
    # Jackson 2 databind is APP_RUNTIME compile scope (Flyway);
    # that also covers the one app test importing it directly.
]
TEST_FRAMEWORK_PREFIXES = (
    "org.junit", "org.assertj", "org.mockito", "org.hamcrest",
    "org.springframework.test", "org.springframework.mock",
    "org.springframework.boot.test",
)


def strip(source):
    source = re.sub(r'"""(?:.|\n)*?"""', '""', source)
    source = re.sub(r'//[^\n]*', '', source)
    source = re.sub(r'/\*(?:.|\n)*?\*/', '', source)
    source = re.sub(r'"(?:\\.|[^"\\])*"', '""', source)
    source = re.sub(r"'(?:\\.|[^'\\])\*'", "''", source)
    return source


def load_table():
    rows = []
    for line in (ROOT / "tools/arch/import-artifact.tsv").read_text().splitlines():
        if not line or line.startswith("#"):
            continue
        prefix, artifact = line.split("\t")[:2]
        rows.append((prefix, artifact))
    return sorted(rows, key=lambda r: -len(r[0]))


TABLE = load_table()


def artifact_for(fqcn):
    for prefix, artifact in TABLE:
        if fqcn == prefix or fqcn.startswith(prefix + "."):
            return artifact
    return None


def scan_files(files):
    """Return (internal targets, external artifacts, unmapped prefixes)."""
    internal, external, unmapped = set(), set(), set()
    for path in files:
        text = strip(path.read_text(encoding="utf-8"))
        for match in re.finditer(r'\b((?:[a-z][\w$]*\.){2,}[A-Z][\w$]*)', text):
            fqcn = match.group(1)
            if fqcn.startswith("com.example.spike."):
                target = fqcn.split(".")[3]
                if target in TIER:
                    internal.add(target)
                continue
            # JDK packages (incl. com.sun.net.httpserver in staying
            # tests): no Maven artifact, never unmapped.
            if fqcn.startswith(("java.", "javax.", "org.w3c.", "org.xml.",
                                "com.sun.", "jdk.", "sun.")):
                continue
            artifact = artifact_for(fqcn)
            if artifact:
                external.add(artifact)
            else:
                pre = []
                for part in fqcn.split("."):
                    if part[0].isupper():
                        break
                    pre.append(part)
                unmapped.add(".".join(pre))
    return internal, external, unmapped


def layout():
    """Map module -> (main java root, test java root or None); app files."""
    if (ROOT / "modules").is_dir():
        main, test = {}, {}
        for module in MODULES:
            base = ROOT / "modules" / TIER[module] / module / "src"
            main[module] = base / "main/java/com/example/spike" / module
            candidate = base / "test/java/com/example/spike" / module
            test[module] = candidate if candidate.is_dir() else None
        app_main = ROOT / "app/src/main/java/com/example/spike"
        app_test = ROOT / "app/src/test/java/com/example/spike"
        return main, test, app_main, app_test, "new"
    spike = ROOT / "src/main/java/com/example/spike"
    main = {m: spike / m for m in MODULES}
    tspike = ROOT / "src/test/java/com/example/spike"
    test = {m: (tspike / m if (tspike / m).is_dir() else None)
            for m in MODULES}
    return main, test, spike, tspike, "old"


def classify_tests(edges):
    """Step8-design section 5: staying module tests vs app tests (old layout)."""
    tspike = ROOT / "src/test/java/com/example/spike"
    stay, app = [], []
    for path in sorted(tspike.rglob("*.java")):
        rel = path.relative_to(tspike)
        if len(rel.parts) == 1:
            app.append(str(rel))
            continue
        module = rel.parts[0]
        source = path.read_text(encoding="utf-8")
        if "@SpringBootTest" in source:
            app.append(str(rel))
            continue
        bad = False
        for match in re.finditer(
                r'\bcom\.example\.spike\.([a-z]+)(?:\.([a-z]+))?\.',
                strip(source)):
            target, layer = match.group(1), match.group(2)
            if target == module or target == "kernel" or target not in TIER:
                continue
            if layer != "api" or target not in edges.get(module, set()):
                bad = True
        if re.search(r'\bcom\.example\.spike\.[A-Z]', strip(source)):
            bad = True
        # Reflection literals are real coupling the import scan misses
        # (WebServerErrorConfigTest -> engineshared.application).
        for match in re.finditer(
                r'"com\.example\.spike\.([a-z]+)\.', source):
            if match.group(1) not in (module, "kernel"):
                bad = True
        (app if bad else stay).append(str(rel))
    return stay, app


def dep_xml(artifact, scope=None, indent="        "):
    group, name = artifact.split(":")
    lines = [f"{indent}<dependency>",
             f"{indent}    <groupId>{group}</groupId>",
             f"{indent}    <artifactId>{name}</artifactId>"]
    if scope:
        lines.append(f"{indent}    <scope>{scope}</scope>")
    if artifact in AWS_EXCLUSIONS:
        lines += [f"{indent}    <exclusions>"]
        for excluded in ("apache-client", "netty-nio-client"):
            lines += [f"{indent}        <exclusion>",
                      f"{indent}            <groupId>software.amazon.awssdk</groupId>",
                      f"{indent}            <artifactId>{excluded}</artifactId>",
                      f"{indent}        </exclusion>"]
        lines += [f"{indent}    </exclusions>"]
    lines.append(f"{indent}</dependency>")
    return lines


def module_pom(module, internal, external, test_external):
    lines = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        '<!-- Generated by tools/arch/generate-poms.py from source imports',
        '     (tools/arch/import-artifact.tsv). Regenerate, do not hand-edit',
        '     dependency lists. -->',
        '<project xmlns="http://maven.apache.org/POM/4.0.0"',
        '         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"',
        '         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">',
        '    <modelVersion>4.0.0</modelVersion>',
        '',
        '    <parent>',
        '        <groupId>com.example</groupId>',
        '        <artifactId>flowable-spike</artifactId>',
        '        <version>0.1.0-SNAPSHOT</version>',
        '        <relativePath>../../../pom.xml</relativePath>',
        '    </parent>',
        '',
        f'    <artifactId>spike-{module}</artifactId>',
        f'    <name>spike-{module}</name>',
        '',
        '    <dependencies>',
    ]
    for target in sorted(internal):
        lines += dep_xml(f"com.example:spike-{target}")
    for artifact in sorted(external):
        lines += dep_xml(artifact)
    for artifact in sorted(test_external):
        lines += dep_xml(artifact, scope="test")
    lines += ['    </dependencies>', '</project>', '']
    return "\n".join(lines)


def app_pom(app_external):
    lines = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        '<!-- Generated by tools/arch/generate-poms.py. Assembly module:',
        f'     all {len(MODULES)} modules + runtime assembly + app test dependencies. -->',
        '<project xmlns="http://maven.apache.org/POM/4.0.0"',
        '         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"',
        '         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">',
        '    <modelVersion>4.0.0</modelVersion>',
        '',
        '    <parent>',
        '        <groupId>com.example</groupId>',
        '        <artifactId>flowable-spike</artifactId>',
        '        <version>0.1.0-SNAPSHOT</version>',
        '        <relativePath>../pom.xml</relativePath>',
        '    </parent>',
        '',
        '    <artifactId>spike-app</artifactId>',
        '    <name>spike-app</name>',
        '',
        '    <dependencies>',
    ]
    for module in MODULES:
        lines += dep_xml(f"com.example:spike-{module}")
    declared = {a for a, _ in APP_RUNTIME}
    for artifact, scope in APP_RUNTIME:
        lines += dep_xml(artifact, scope=scope)
    for artifact in sorted(app_external - declared):
        lines += dep_xml(artifact)
    for artifact in APP_TEST:
        lines += dep_xml(artifact, scope="test")
    lines += [
        '    </dependencies>',
        '',
        '    <build>',
        '        <plugins>',
        '            <plugin>',
        '                <groupId>org.springframework.boot</groupId>',
        '                <artifactId>spring-boot-maven-plugin</artifactId>',
        '            </plugin>',
        '        </plugins>',
        '    </build>',
        '</project>',
        '',
    ]
    return "\n".join(lines)


def root_pom(all_external):
    lines = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        '<!-- Generated by tools/arch/generate-poms.py (step 8b). Parent +',
        '     aggregator: modules listed directly, no intermediate poms in',
        '     modules/ or tier folders (step8-design.md section 0/4). -->',
        '<project xmlns="http://maven.apache.org/POM/4.0.0"',
        '         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"',
        '         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">',
        '    <modelVersion>4.0.0</modelVersion>',
        '',
        '    <parent>',
        '        <groupId>org.springframework.boot</groupId>',
        '        <artifactId>spring-boot-starter-parent</artifactId>',
        '        <version>4.0.10</version>',
        '        <relativePath/>',
        '    </parent>',
        '',
        '    <groupId>com.example</groupId>',
        '    <artifactId>flowable-spike</artifactId>',
        '    <version>0.1.0-SNAPSHOT</version>',
        '    <packaging>pom</packaging>',
        '    <name>flowable-spike</name>',
        '    <description>Flowable OSS reimplementation, Maven multi-module (step 8)</description>',
        '',
        '    <properties>',
        '        <java.version>21</java.version>',
        '        <flowable.version>8.0.0</flowable.version>',
        '        <aws-sdk.version>2.29.52</aws-sdk.version>',
        '        <camel.version>4.8.5</camel.version>',
        # L55 advisory pins (2027-01-02, Trivy+OSV offline scan of
        # 458 Maven components): Boot-managed version properties
        # raised to the first fixed release; see
        # docs/supplychain-decisions.md and ci/maven-vuln-gate.py.
        '        <tomcat.version>11.0.29</tomcat.version>',
        '        <kafka.version>4.3.2</kafka.version>',
        '        <httpclient5.version>5.6.4</httpclient5.version>',
        '        <httpcore5.version>5.4.3</httpcore5.version>',
        '        <opentelemetry.version>1.67.0</opentelemetry.version>',
        '        <poi.version>5.4.1</poi.version>',
        '        <pdfbox.version>3.0.5</pdfbox.version>',
        '        <jasperreports.version>7.1.1</jasperreports.version>',
        '        <jfreechart.version>1.5.6</jfreechart.version>',
        '        <ical4j.version>4.5.2</ical4j.version>',
        '    </properties>',
        '',
        '    <modules>',
        '        <module>app</module>',
    ]
    for tier in ("kernel", "core", "platform", "surface"):
        for module in MODULES:
            if TIER[module] == tier:
                lines.append(
                    f'        <module>modules/{tier}/{module}</module>')
    lines += [
        '    </modules>',
        '',
        '    <dependencyManagement>',
        '        <dependencies>',
    ]
    for module in MODULES:
        group, name = "com.example", f"spike-{module}"
        lines += [
            '            <dependency>',
            f'                <groupId>{group}</groupId>',
            f'                <artifactId>{name}</artifactId>',
            '                <version>${project.version}</version>',
            '            </dependency>',
        ]
    managed = []
    for artifact in sorted(set(all_external) | set(FORCED_MANAGED)):
        if artifact in FORCED_MANAGED:
            managed.append((artifact, FORCED_MANAGED[artifact]))
            continue
        version = VERSIONS.get(artifact)
        if version is None:
            for prefix, candidate in VERSION_PREFIXES:
                if artifact.startswith(prefix):
                    version = candidate
                    break
        if version is not None:
            managed.append((artifact, version))
    for artifact, version in managed:
        group, name = artifact.split(":")
        lines += [
            '            <dependency>',
            f'                <groupId>{group}</groupId>',
            f'                <artifactId>{name}</artifactId>',
            f'                <version>{version}</version>',
            '            </dependency>',
        ]
    lines += [
        '        </dependencies>',
        '    </dependencyManagement>',
        '',
        '    <build>',
        '        <pluginManagement>',
        '            <plugins>',
        '                <plugin>',
        '                    <groupId>org.apache.maven.plugins</groupId>',
        '                    <artifactId>maven-surefire-plugin</artifactId>',
        '                    <configuration>',
        '                        <!-- -pl <module> -am -Dtest=X must not fail',
        '                             modules that do not contain X. -->',
        '                        <failIfNoSpecifiedTests>false</failIfNoSpecifiedTests>',
        '                    </configuration>',
        '                </plugin>',
        '                <plugin>',
        '                    <groupId>org.apache.maven.plugins</groupId>',
        '                    <artifactId>maven-enforcer-plugin</artifactId>',
        '                    <executions>',
        '                        <execution>',
        '                            <id>enforce</id>',
        '                            <goals>',
        '                                <goal>enforce</goal>',
        '                            </goals>',
        '                            <configuration>',
        '                                <rules>',
        '                                    <requireJavaVersion>',
        '                                        <version>[21,)</version>',
        '                                    </requireJavaVersion>',
        '                                    <banDuplicatePomDependencyVersions/>',
        '                                </rules>',
        '                            </configuration>',
        '                        </execution>',
        '                    </executions>',
        '                </plugin>',
        '            </plugins>',
        '        </pluginManagement>',
        '        <plugins>',
        '            <plugin>',
        '                <groupId>org.apache.maven.plugins</groupId>',
        '                <artifactId>maven-enforcer-plugin</artifactId>',
        '            </plugin>',
        '        </plugins>',
        '    </build>',
        '</project>',
        '',
    ]
    return "\n".join(lines)


def main():
    main_roots, test_roots, app_main, _, layout_name = layout()
    edges, externals, unmapped_all = {}, {}, collections.Counter()
    for module in MODULES:
        files = sorted(main_roots[module].rglob("*.java"))
        internal, external, unmapped = scan_files(files)
        internal.discard(module)
        edges[module] = internal
        # spring-web signatures expose spring-core types (MediaType
        # extends MimeType); modules without spring-context still need
        # spring-core on the compile classpath (hub).
        if "org.springframework:spring-web" in external:
            external.add("org.springframework:spring-core")
        externals[module] = external | set(MODULE_FIXED.get(module, []))
        for prefix in unmapped:
            unmapped_all[f"{module}:{prefix}"] += 1
    # App main files sit in the root package (old layout: beside modules).
    app_files = sorted(p for p in app_main.glob("*.java"))
    _, app_external, app_unmapped = scan_files(app_files)
    for prefix in app_unmapped:
        unmapped_all[f"app:{prefix}"] += 1
    if unmapped_all:
        print("UNMAPPED external prefixes (fail-closed):", file=sys.stderr)
        for item in sorted(unmapped_all):
            print(" ", item, file=sys.stderr)
        return 1

    edge_count = sum(len(v - {"kernel"}) for v in edges.values())
    kernel_consumers = sorted(m for m in MODULES if "kernel" in edges[m])
    print(f"layout={layout_name} modules={len(MODULES)} "
          f"internalEdges={edge_count} "
          f"kernelConsumers={len(kernel_consumers)}")
    baseline = ROOT / "src/test/resources/architecture-baseline.txt"
    if not baseline.exists():
        baseline = (ROOT / "app/src/test/resources"
                    / "architecture-baseline.txt")
    if baseline.exists():
        expected = {line[5:].split("=")[0].strip()
                    for line in baseline.read_text().splitlines()
                    if line.startswith("edge.")}
        actual = {f"{m}->{t}" for m in MODULES
                  for t in edges[m] if t != "kernel"}
        print(f"baselineEdges={len(expected)} "
              f"scanMinusBaseline={sorted(actual - expected)} "
              f"baselineMinusScan={sorted(expected - actual)}")
        if actual != expected:
            return 1

    # Staying module tests: old layout via classification, new layout as-is.
    if layout_name == "old":
        stay, app_tests = classify_tests(edges)
        print(f"tests stay={len(stay)} app={len(app_tests)}")
        for item in stay:
            print(f"  STAY {item}")
        stay_by_module = collections.defaultdict(list)
        tspike = ROOT / "src/test/java/com/example/spike"
        for item in stay:
            stay_by_module[item.split("/")[0]].append(tspike / item)
    else:
        stay_by_module = {}
        for module in MODULES:
            root = test_roots[module]
            if root is not None:
                stay_by_module[module] = sorted(root.rglob("*.java"))
        print("tests stay=" + str(sum(len(v) for v in
                                      stay_by_module.values())))

    test_externals = {}
    for module in MODULES:
        files = stay_by_module.get(module, [])
        if not files:
            test_externals[module] = set()
            continue
        _, external, unmapped = scan_files(files)
        # Test-framework imports come from spring-boot-starter-test.
        framework = {p for p in unmapped
                     if p.startswith(TEST_FRAMEWORK_PREFIXES)}
        rest = unmapped - framework
        if rest:
            print(f"UNMAPPED test prefixes {module}: {sorted(rest)}",
                  file=sys.stderr)
            return 1
        test_externals[module] = (
            {"org.springframework.boot:spring-boot-starter-test"}
            | (external - externals[module]))

    staging = ROOT / "tools/arch/staging-poms"
    outputs = {staging / "pom.xml": None, staging / "app/pom.xml": None}
    all_external = set(app_external)
    all_external |= {a for a, _ in APP_RUNTIME} | set(APP_TEST)
    for module in MODULES:
        all_external |= externals[module] | test_externals[module]
    outputs[staging / "pom.xml"] = root_pom(all_external)
    outputs[staging / "app/pom.xml"] = app_pom(app_external)
    for module in MODULES:
        path = staging / "modules" / TIER[module] / module / "pom.xml"
        outputs[path] = module_pom(module, edges[module],
                                   externals[module],
                                   test_externals[module])
    for path, content in outputs.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
    print(f"staging poms written: {len(outputs)}")

    placed = {staging / "pom.xml": ROOT / "pom.xml",
              staging / "app/pom.xml": ROOT / "app/pom.xml"}
    for module in MODULES:
        placed[staging / "modules" / TIER[module] / module / "pom.xml"] = (
            ROOT / "modules" / TIER[module] / module / "pom.xml")
    if "--place" in sys.argv:
        for source, target in placed.items():
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(source, target)
        print(f"placed poms: {len(placed)}")
    if "--check" in sys.argv:
        diff = [str(t) for s, t in placed.items()
                if not t.exists() or t.read_bytes() != s.read_bytes()]
        print(f"placed-vs-staging diff: {diff}")
        return 1 if diff else 0
    return 0


if __name__ == "__main__":
    sys.exit(main())
