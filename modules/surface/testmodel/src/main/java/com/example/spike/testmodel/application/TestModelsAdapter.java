package com.example.spike.testmodel.application;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.design.api.VersionedModelException;
import com.example.spike.testmodel.api.TestModels;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/** Adapter for the Inspect test-set contract (step 6b B2). */
@Component
public class TestModelsAdapter implements TestModels {

    private final TestModelDefinitionService definitions;
    private final TestModelRuntimeService runtime;

    public TestModelsAdapter(TestModelDefinitionService definitions,
                             TestModelRuntimeService runtime) {
        this.definitions = definitions;
        this.runtime = runtime;
    }

    @Override
    public List<TestModelView> list(String tenant) {
        return definitions.listModels(tenant).stream()
                .map(model -> new TestModelView(model.key(),
                        model.name(), model.version(), model.content()))
                .toList();
    }

    @Override
    public Map<String, Object> run(String tenant, String userId,
                                   Set<String> groups, String key) {
        return runtime.run(tenant, userId, groups, key);
    }

    @Override
    public TestModelView save(String tenant, String key,
                              JsonNode content, boolean overwrite) {
        boolean exists = definitions.listModels(tenant).stream()
                .anyMatch(model -> key != null
                        && key.equals(model.key()));
        if (exists && !overwrite) {
            throw VersionedModelException.conflict(
                    "Test model " + key + " already exists");
        }
        var saved = definitions.deployModel(tenant, key, content);
        return new TestModelView(saved.key(), saved.name(),
                saved.version(), saved.content());
    }
}
