package com.example.spike.testmodel.application;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.testmodel.api.TestModels;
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
}
