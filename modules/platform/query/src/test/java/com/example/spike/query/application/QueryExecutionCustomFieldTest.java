package com.example.spike.query.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.query.application.QueryDefinitionService
        .QueryModel;
import com.example.spike.search.api.SearchItems;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * B8 end to end: a model-extractor custom field carried by
 * SearchItems.Item reaches the query row as {value, analyzer} and
 * matches through variables.&lt;field&gt; with analyzer semantics
 * (standard = diacritic-folded tokens, keyword = exact).
 */
class QueryExecutionCustomFieldTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private QueryExecutionService service(String templateFilter,
                                          List<SearchItems.Item> items) {
        QueryDefinitionService definitions =
                mock(QueryDefinitionService.class);
        var content = mapper.createObjectNode();
        content.put("templateFilter", templateFilter);
        when(definitions.getModel("t1", "q1")).thenReturn(
                new QueryModel("id1", "q1", "Q", 1, content, 0,
                        Instant.now()));
        SearchItems searchItems = (tenant, userId, groups, types) ->
                items;
        QueryAggregationService aggregations =
                mock(QueryAggregationService.class);
        when(aggregations.compute(any(), any()))
                .thenReturn(Map.of());
        return new QueryExecutionService(definitions,
                new QueryTemplateRenderer(), new BoolQueryEvaluator(),
                searchItems, aggregations);
    }

    private SearchItems.Item item(String id, String region,
                                  String analyzer) {
        return new SearchItems.Item("t1", "case", id, "loan", "Loan",
                null, null, "active", "active", null, null, "user1",
                "cmmn", Map.of(), Instant.now(), null,
                Map.of("region", Map.of("value", region,
                        "analyzer", analyzer)),
                Map.of("region", analyzer));
    }

    @Test
    void standardAnalyzerCustomFieldMatchesFoldedTokens() {
        var service = service(
                "{\"bool\":{\"must\":[{\"match\":"
                        + "{\"variables.region\":\"ha noi\"}}]}}",
                List.of(item("c1", "Hà Nội", "standard"),
                        item("c2", "Đà Nẵng", "standard")));
        Map<String, Object> result = service.execute("t1", "user1",
                Set.of(), "q1", false, mapper.createObjectNode());
        assertThat(result.get("total")).isEqualTo(1);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> data =
                (List<Map<String, Object>>) result.get("data");
        assertThat(data.get(0).get("id")).isEqualTo("c1");
        // The row itself carries the custom field + analyzer view.
        assertThat(data.get(0).get("customFields").toString())
                .contains("Hà Nội").contains("standard");
        assertThat(data.get(0).get("analyzers"))
                .isEqualTo(Map.of("region", "standard"));
    }

    @Test
    void keywordAnalyzerCustomFieldRequiresExactValue() {
        var service = service(
                "{\"bool\":{\"must\":[{\"match\":"
                        + "{\"variables.region\":\"ha\"}}]}}",
                List.of(item("c1", "Hà Nội", "keyword")));
        Map<String, Object> result = service.execute("t1", "user1",
                Set.of(), "q1", false, mapper.createObjectNode());
        assertThat(result.get("total")).isEqualTo(0);
    }

    @Test
    void nestedVariablesQuerySeesCustomField() {
        var service = service(
                "{\"bool\":{\"must\":[{\"nested\":{\"path\":"
                        + "\"variables\",\"query\":{\"bool\":{\"must\":["
                        + "{\"term\":{\"variables.name\":\"region\"}},"
                        + "{\"term\":{\"variables.textValueKeyword\":"
                        + "\"Hà Nội\"}}]}}}}]}}",
                List.of(item("c1", "Hà Nội", "standard"),
                        item("c2", "Huế", "standard")));
        Map<String, Object> result = service.execute("t1", "user1",
                Set.of(), "q1", false, mapper.createObjectNode());
        assertThat(result.get("total")).isEqualTo(1);
    }
}
