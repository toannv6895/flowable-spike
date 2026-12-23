package com.example.spike;

import java.util.List;

import com.example.spike.design.api.VersionedModelDeployContribution;
import com.example.spike.design.api.VersionedModelReadContribution;
import com.example.spike.design.application.AppPackageService;
import com.example.spike.design.application.ModelReferenceScanner;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Step 6b B2 hard gate: the versioned-model SPI type set is exactly
 * user/businessApi/test on both surfaces; a missing or duplicated
 * contribution fails construction (startup) instead of silently
 * dropping a model type from reference scans or package deploy.
 */
class VersionedModelContributionTest {

    private static VersionedModelReadContribution read(String type) {
        return new VersionedModelReadContribution() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public List<VersionedRow> rows(String tenant) {
                return List.of();
            }
        };
    }

    private static VersionedModelDeployContribution deploy(String type) {
        return new VersionedModelDeployContribution() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public ObjectNode modelSnapshot(String tenant, String key) {
                return null;
            }

            @Override
            public int modelVersion(String tenant, String key) {
                return 0;
            }

            @Override
            public int deployModel(String tenant, String key,
                                   JsonNode content) {
                return 0;
            }
        };
    }

    private static ModelReferenceScanner scanner(
            List<VersionedModelReadContribution> contributions) {
        return new ModelReferenceScanner(null, null, null, null, null,
                null, contributions);
    }

    private static AppPackageService appPackage(
            List<VersionedModelDeployContribution> contributions) {
        return new AppPackageService(null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null,
                null, null, null, null, contributions, null);
    }

    @Test
    void readContributionSetMustBeExact() {
        scanner(List.of(read("user"), read("businessApi"), read("test")));
        IllegalStateException missing = assertThrows(
                IllegalStateException.class,
                () -> scanner(List.of(read("user"), read("test"))));
        assertTrue(missing.getMessage().contains("exactly"));
        IllegalStateException duplicate = assertThrows(
                IllegalStateException.class,
                () -> scanner(List.of(read("user"), read("user"),
                        read("businessApi"), read("test"))));
        assertTrue(duplicate.getMessage().contains("Duplicate"));
    }

    @Test
    void deployContributionSetMustBeExact() {
        appPackage(List.of(deploy("user"), deploy("businessApi"),
                deploy("test")));
        IllegalStateException missing = assertThrows(
                IllegalStateException.class,
                () -> appPackage(List.of(deploy("businessApi"),
                        deploy("test"))));
        assertTrue(missing.getMessage().contains("exactly"));
        IllegalStateException duplicate = assertThrows(
                IllegalStateException.class,
                () -> appPackage(List.of(deploy("test"), deploy("test"),
                        deploy("user"), deploy("businessApi"))));
        assertTrue(duplicate.getMessage().contains("Duplicate"));
    }
}
