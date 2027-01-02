package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.form.application.FormDatasourceService;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.masterdata.api.MasterDataCollection;
import com.example.spike.masterdata.api.MasterDataService;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.ObjectMapper;

/** Autocomplete thống nhất: masterData/dictionary/record search + raw fill fields. */
class FormAutocompleteTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @SuppressWarnings("unchecked")
    private <T> T proxy(Class<T> type, Map<String, Object> answers) {
        return (T) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {type}, (p, method, args) -> {
                    if (!answers.containsKey(method.getName())) {
                        throw new UnsupportedOperationException(method.getName());
                    }
                    Object answer = answers.get(method.getName());
                    return answer instanceof java.util.function.Function<?, ?> fn
                            ? ((java.util.function.Function<Object[], Object>) fn).apply(args)
                            : answer;
                });
    }

    private FormDatasourceService service() {
        MasterDataService master = proxy(MasterDataService.class, Map.of(
                "items", List.of(
                        new MasterDataCollection.Item("1", "Khách A", "KH-A", 1, false,
                                Map.of("phone", "0901")),
                        new MasterDataCollection.Item("2", "Khách B", "KH-B", 2, false,
                                Map.of()))));
        DataDictionaryService dictionary = proxy(DataDictionaryService.class, Map.of(
                "getRequired", new DataDictionaryDefinition("erp", "ERP", "t1", 1,
                        List.of(new DataDictionaryDefinition.TypeDef("Unit", "enum",
                                List.of(), null, List.of("cai", "hop"),
                                Map.of("cai", "Cái", "hop", "Hộp"))))));
        RecordView product = new RecordView(UUID.randomUUID(), "t1", "product", 1,
                null, null, "SP-1", null, null,
                Map.of("code", "SP-1", "name", "Sản phẩm một", "unit", "cai",
                        "price", "15000", "stock", "42"),
                1, Instant.now(), "u1", Instant.now(), "u1", null);
        RecordStore store = proxy(RecordStore.class, Map.of(
                "definition", Optional.of(new RecordTypeDefinition("t1", "product", 1,
                        RecordTypeDefinition.DefinitionStatus.PUBLISHED, "erp",
                        List.of(), List.of(), null, "hash", Map.of())),
                "query", new RecordPage(List.of(product), null, 1)));
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("dictionary", dictionary);
        beans.addBean("store", store);
        return new FormDatasourceService(master, null, null,
                new CurrentUserContext(), null,
                beans.getBeanProvider(DataDictionaryService.class),
                beans.getBeanProvider(RecordStore.class),
                beans.getBeanProvider(com.example.spike.datasource.api.DataSourceRegistry.class), beans.getBeanProvider(com.example.spike.dataobject.api.GridDataQuery.class));
    }

    @Test
    void masterDataSearchMatchesCodeAndKeepsRawFields() throws Exception {
        var result = service().autocomplete("u1", "t1", Set.of(), mapper.readTree(
                "{\"datasource\":{\"type\":\"masterData\",\"collectionKey\":\"customers\","
                        + "\"valueField\":\"value\",\"searchFields\":[\"value\",\"label\"]},"
                        + "\"query\":\"kh-a\"}"));
        var items = (tools.jackson.databind.node.ArrayNode) result.get("items");
        assertThat(items.size()).isEqualTo(1);
        assertThat(items.get(0).get("value").asString()).isEqualTo("KH-A");
        assertThat(items.get(0).get("phone").asString()).isEqualTo("0901");
    }

    @Test
    void dictionaryEnumSearch() throws Exception {
        var result = service().autocomplete("u1", "t1", Set.of(), mapper.readTree(
                "{\"datasource\":{\"type\":\"dictionary\",\"dictionaryKey\":\"erp\","
                        + "\"typeName\":\"Unit\"},\"query\":\"hộp\"}"));
        var items = (tools.jackson.databind.node.ArrayNode) result.get("items");
        assertThat(items.size()).isEqualTo(1);
        assertThat(items.get(0).get("value").asString()).isEqualTo("hop");
    }

    @Test
    void recordCatalogKeepsFillFields() throws Exception {
        var result = service().autocomplete("u1", "t1", Set.of("sales"),
                mapper.readTree(
                        "{\"datasource\":{\"type\":\"record\",\"typeKey\":\"product\","
                                + "\"valueField\":\"code\",\"labelField\":\"name\","
                                + "\"searchFields\":[\"code\",\"name\"],"
                                + "\"fill\":{\"productName\":\"name\",\"unit\":\"unit\","
                                + "\"price\":\"price\",\"stock\":\"stock\"}},"
                                + "\"query\":\"SP\"}"));
        var items = (tools.jackson.databind.node.ArrayNode) result.get("items");
        assertThat(items.size()).isEqualTo(1);
        assertThat(items.get(0).get("label").asString()).isEqualTo("Sản phẩm một");
        assertThat(items.get(0).get("value").asString()).isEqualTo("SP-1");
        assertThat(items.get(0).get("price").asString()).isEqualTo("15000");
        assertThat(items.get(0).get("stock").asString()).isEqualTo("42");
    }
}
