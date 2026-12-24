import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import com.example.spike.SpikeApplication;
import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectInstance;
import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.dataobject.api.DataObjectMigrationService;
import com.example.spike.dataobject.api.DataObjectMigrationService.MigrationReport;
import com.example.spike.dataobject.api.StorageTypes;
import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.datadictionary.api.TypeKinds;
import com.example.spike.kernel.context.CurrentUserContext;
import tools.jackson.databind.ObjectMapper;

/**
 * QA cổng GĐ1 E3/E5: diễn tập cắt chuyển + rollback trên PostgreSQL
 * thật (P3.4/P5.5). Không phơi REST ở GĐ1 nên drill chạy qua bean
 * service trong cùng ngữ cảnh Spring (profile dev,postgres), dữ
 * liệu tenant mẫu riêng, checksum đối soát hai phía, ghi sau cắt
 * chuyển qua API cũ (adapter) rồi lùi mất mát 0.
 *
 * Chạy trên EC2 sau khi đóng gói app jar:
 *   javac -cp app/target/spike-app-0.1.0-SNAPSHOT.jar -d /tmp/qa-gd1 \
 *     qa/gd1/CutoverDrill.java   (cần classpath đầy đủ: dùng
 *     mvn dependency:build-classpath hoặc loader.path của fat jar)
 *   java -Dloader.path=/tmp/qa-gd1 -Dloader.main=CutoverDrill \
 *     -cp app/target/spike-app-0.1.0-SNAPSHOT.jar \
 *     org.springframework.boot.loader.launch.PropertiesLauncher
 * Biến môi trường datasource/profile như lúc boot app postgres.
 * Thoát 0 = PASS, 1 = FAIL (in từng bước DRILL ...).
 */
public final class CutoverDrill {

    private static final String TENANT = "qa-drill";
    private static final String KEY = "qa_drill_order";

    public static void main(String[] args) throws Exception {
        int failures = 0;
        try (ConfigurableApplicationContext ctx =
                new SpringApplicationBuilder(SpikeApplication.class)
                        .web(WebApplicationType.NONE)
                        .run(args)) {
            CurrentUserContext userContext =
                    ctx.getBean(CurrentUserContext.class);
            userContext.set(new CurrentUserContext.Principal(
                    "qa-admin", TENANT, Set.of("admin", "sales")));
            ObjectMapper mapper = new ObjectMapper();

            ctx.getBean(DataDictionaryService.class).deploy(
                    new DataDictionaryDefinition("qa-drill-dict",
                            "Drill", TENANT, 1,
                            List.of(new DataDictionaryDefinition.TypeDef(
                                    "DrillOrder",
                                    TypeKinds.OBJECT,
                                    List.of(
                                            new DataDictionaryDefinition.FieldDef(
                                                    "code", "string", true,
                                                    null, Map.of(), 1),
                                            new DataDictionaryDefinition.FieldDef(
                                                    "amount", "decimal",
                                                    false, null, Map.of(), 2)),
                                    null, null, Map.of()))));
            ctx.getBean(DataObjectDefinitionService.class).deploy(
                    new DataObjectDefinition(KEY, "Drill Order", TENANT, 1,
                            "qa-drill-dict", "DrillOrder",
                            StorageTypes.INTERNAL, null, Map.of(),
                            "code", "code", List.of("sales"), List.of()));

            DataObjectInstanceService instances =
                    ctx.getBean(DataObjectInstanceService.class);
            DataObjectInstance a = instances.create(KEY, mapper.readTree(
                    "{\"code\":\"A-1\",\"amount\":10.50}"));
            DataObjectInstance b = instances.create(KEY, mapper.readTree(
                    "{\"code\":\"A-2\",\"amount\":20}"));
            failures += check("legacy create 2 instances",
                    a.id() != null && b.id() != null,
                    a.id() + "," + b.id());

            DataObjectMigrationService migration =
                    ctx.getBean(DataObjectMigrationService.class);
            MigrationReport dry = migration.dryRun(TENANT, KEY);
            failures += check("dryRun clean + checksum",
                    dry.dirtyTotal() == 0 && dry.legacyCount() == 2,
                    dry.toString());

            MigrationReport applied =
                    migration.apply(TENANT, KEY, "qa-admin", false);
            failures += check("apply RECORD + checksumMatch",
                    applied.checksumMatch()
                            && migration.state(TENANT, KEY)
                                    == DataObjectMigrationService
                                            .CutoverState.RECORD,
                    applied.toString());

            DataObjectInstance after = instances.get(KEY, a.id());
            failures += check("adapter read keeps id+data",
                    after != null
                            && "A-1".equals(after.data().path("code")
                                    .asText()),
                    String.valueOf(after));

            MigrationReport verified = migration.verify(TENANT, KEY);
            failures += check("verify dual-read checksumMatch",
                    verified.checksumMatch(), verified.toString());

            DataObjectInstance c = instances.create(KEY, mapper.readTree(
                    "{\"code\":\"A-3\",\"amount\":30.25}"));
            failures += check("write after cutover via legacy API",
                    c.id() != null, String.valueOf(c.id()));

            MigrationReport rolled =
                    migration.rollback(TENANT, KEY, "qa-admin");
            failures += check("rollback LEGACY + checksumMatch",
                    rolled.checksumMatch()
                            && migration.state(TENANT, KEY)
                                    == DataObjectMigrationService
                                            .CutoverState.LEGACY,
                    rolled.toString());

            List<DataObjectInstance> all = instances.listAll(KEY);
            failures += check("rollback loss=0 (3 instances incl. post-cutover)",
                    all.size() == 3,
                    "size=" + all.size() + " " + all);
        }
        System.out.println(failures == 0
                ? "DRILL VERDICT PASS" : "DRILL VERDICT FAIL " + failures);
        System.exit(failures == 0 ? 0 : 1);
    }

    private static int check(String name, boolean ok, String detail) {
        System.out.println("DRILL " + (ok ? "PASS " : "FAIL ") + name
                + (ok ? "" : " :: " + detail));
        return ok ? 0 : 1;
    }
}
