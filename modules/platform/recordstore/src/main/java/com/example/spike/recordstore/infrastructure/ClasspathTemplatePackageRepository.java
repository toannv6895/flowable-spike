package com.example.spike.recordstore.infrastructure;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Repository;

import com.example.spike.recordstore.application.TemplatePackage;
import com.example.spike.recordstore.application.TemplatePackageLoader;
import com.example.spike.recordstore.application.TemplatePackageRepository;

/**
 * Gói template đóng trong classpath
 * {@code record-templates/<key>/*.json} (GĐ6 §3.5). Nạp lười một
 * lần rồi giữ trong bộ nhớ: gói là dữ liệu đóng băng theo bản
 * phát hành, không sửa lúc chạy.
 */
@Repository
public class ClasspathTemplatePackageRepository
        implements TemplatePackageRepository {

    private static final String BASE = "record-templates/";
    private static final List<String> FILES = List.of(
            TemplatePackageLoader.MANIFEST, TemplatePackageLoader.TYPES,
            TemplatePackageLoader.ACTIONS, TemplatePackageLoader.GRANTS,
            TemplatePackageLoader.REPORTS,
            TemplatePackageLoader.PRINT_TEMPLATES,
            TemplatePackageLoader.SAMPLE,
            TemplatePackageLoader.DEFINITIONS,
            TemplatePackageLoader.SURFACE_ACCESS,
            TemplatePackageLoader.APPROVALS,
            TemplatePackageLoader.APP,
            TemplatePackageLoader.PERSONAS,
            TemplatePackageLoader.MODELS);

    private final TemplatePackageLoader loader;
    private volatile List<TemplatePackage> cache;

    public ClasspathTemplatePackageRepository(
            TemplatePackageLoader loader) {
        this.loader = loader;
    }

    @Override
    public List<TemplatePackage> list() {
        List<TemplatePackage> loaded = cache;
        if (loaded == null) {
            synchronized (this) {
                loaded = cache;
                if (loaded == null) {
                    loaded = loadAll();
                    cache = loaded;
                }
            }
        }
        return loaded;
    }

    @Override
    public Optional<TemplatePackage> find(String templateKey) {
        return list().stream()
                .filter(pkg -> pkg.templateKey().equals(templateKey))
                .findFirst();
    }

    private List<TemplatePackage> loadAll() {
        PathMatchingResourcePatternResolver resolver =
                new PathMatchingResourcePatternResolver();
        List<TemplatePackage> out = new ArrayList<>();
        try {
            Resource[] manifests = resolver.getResources(
                    "classpath*:" + BASE + "*/"
                            + TemplatePackageLoader.MANIFEST);
            for (Resource manifest : manifests) {
                String path = manifest.getURL().getPath();
                String dir = path.substring(
                        path.lastIndexOf(BASE) + BASE.length(),
                        path.lastIndexOf('/'));
                Map<String, String> files = new HashMap<>();
                for (String file : FILES) {
                    Resource resource = resolver.getResource(
                            "classpath:" + BASE + dir + "/" + file);
                    if (resource.exists()) {
                        files.put(file, resource.getContentAsString(
                                StandardCharsets.UTF_8));
                    }
                }
                out.add(loader.load(files));
            }
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Không nạp được gói template đóng sẵn", e);
        }
        out.sort(Comparator.comparing(TemplatePackage::templateKey));
        return List.copyOf(out);
    }
}
