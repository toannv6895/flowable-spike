package com.example.spike.recordstore.application;

import java.util.List;
import java.util.Optional;

/**
 * Nguồn gói template đóng sẵn. Bản cài thật đọc classpath
 * {@code record-templates/<key>/}; test cấp gói trong bộ nhớ.
 */
public interface TemplatePackageRepository {

    List<TemplatePackage> list();

    Optional<TemplatePackage> find(String templateKey);
}
