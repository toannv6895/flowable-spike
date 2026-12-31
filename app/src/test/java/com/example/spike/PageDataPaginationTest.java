package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Datatable data pagination over HTTP: GET /api/pages/{key}/data must honour
 * the amis CRUD query (page/perPage/orderBy/orderDir/keyword) instead of
 * returning every row, with total counted after the keyword filter and
 * before pagination. A static datasource with 100 rows (ids 1..100, every
 * tenth named "Alpha n", the rest "Row nnn", code "CODE-nnn", amount n*10)
 * makes each slice/filter/sort exactly assertable.
 */
@SpringBootTest
class PageDataPaginationTest {

    private static final String TENANT = "pagination-tenant";
    private static final String PAGE_KEY = "paginationPage";
    private static final String FILTERED_PAGE_KEY = "paginationFilteredPage";
    private static final int ROW_COUNT = 100;

    @Autowired private WebApplicationContext context;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        deployPage(PAGE_KEY, null);
        deployPage(FILTERED_PAGE_KEY, "code");
    }

    @AfterEach
    void tearDown() throws Exception {
        mockMvc.perform(as(delete("/api/pages/" + PAGE_KEY)))
                .andExpect(status().isNoContent());
        mockMvc.perform(as(delete("/api/pages/" + FILTERED_PAGE_KEY)))
                .andExpect(status().isNoContent());
    }

    @Test
    void secondPageReturnsFiveRowsWithFullTotal() throws Exception {
        JsonNode data = data(PAGE_KEY, "page", "2", "perPage", "5");

        assertThat(data.get("total").asInt()).isEqualTo(ROW_COUNT);
        assertThat(ids(data)).containsExactly(6, 7, 8, 9, 10);
    }

    @Test
    void keywordFiltersAcrossStringValuesCaseInsensitively() throws Exception {
        // No filterField on the page: every string value is searched, so
        // "ALPHA" finds the ten "Alpha n" names and total shrinks to 10.
        JsonNode data = data(PAGE_KEY, "keyword", "ALPHA", "perPage", "5", "page", "2");

        assertThat(data.get("total").asInt()).isEqualTo(10);
        assertThat(ids(data)).containsExactly(60, 70, 80, 90, 100);
    }

    @Test
    void keywordFiltersOnlyTheDeclaredFilterField() throws Exception {
        // filterField=code: "alpha" only appears in names, so nothing matches.
        JsonNode byName = data(FILTERED_PAGE_KEY, "keyword", "alpha");
        assertThat(byName.get("total").asInt()).isZero();
        assertThat(byName.get("items").size()).isZero();

        // "code-01" matches CODE-010..CODE-019 only.
        JsonNode byCode = data(FILTERED_PAGE_KEY, "keyword", "code-01", "perPage", "200");
        assertThat(byCode.get("total").asInt()).isEqualTo(10);
        assertThat(ids(byCode)).containsExactly(10, 11, 12, 13, 14, 15, 16, 17, 18, 19);

        // The same filter through a parameter named after the filterField.
        JsonNode byParam = data(FILTERED_PAGE_KEY, "code", "CODE-007");
        assertThat(byParam.get("total").asInt()).isEqualTo(1);
        assertThat(ids(byParam)).containsExactly(7);
    }

    @Test
    void sortDescendingByNumberAndByString() throws Exception {
        JsonNode byAmount = data(PAGE_KEY,
                "orderBy", "amount", "orderDir", "desc", "perPage", "5");
        assertThat(byAmount.get("total").asInt()).isEqualTo(ROW_COUNT);
        assertThat(ids(byAmount)).containsExactly(100, 99, 98, 97, 96);

        JsonNode byCode = data(PAGE_KEY,
                "orderBy", "code", "orderDir", "desc", "perPage", "3");
        assertThat(ids(byCode)).containsExactly(100, 99, 98);

        JsonNode ascending = data(PAGE_KEY,
                "orderBy", "amount", "orderDir", "asc", "page", "2", "perPage", "5");
        assertThat(ids(ascending)).containsExactly(6, 7, 8, 9, 10);
    }

    @Test
    void defaultsAndClamps() throws Exception {
        // No query at all: first page at the default size of 20.
        JsonNode defaults = data(PAGE_KEY);
        assertThat(defaults.get("total").asInt()).isEqualTo(ROW_COUNT);
        assertThat(defaults.get("items").size()).isEqualTo(20);
        assertThat(ids(defaults).get(0)).isEqualTo(1);

        // Empty values, as amis sends for unset sort/filter variables.
        JsonNode empty = data(PAGE_KEY,
                "page", "", "perPage", "", "orderBy", "", "orderDir", "", "keyword", "");
        assertThat(empty.get("items").size()).isEqualTo(20);
        assertThat(empty.get("total").asInt()).isEqualTo(ROW_COUNT);

        // page/perPage below the range clamp to 1.
        JsonNode clampedLow = data(PAGE_KEY, "page", "0", "perPage", "0");
        assertThat(ids(clampedLow)).containsExactly(1);
        assertThat(clampedLow.get("total").asInt()).isEqualTo(ROW_COUNT);

        // perPage above the cap clamps instead of erroring; all 100 rows fit.
        JsonNode clampedHigh = data(PAGE_KEY, "perPage", "10000");
        assertThat(clampedHigh.get("items").size()).isEqualTo(ROW_COUNT);

        // A page past the end is empty but keeps the filtered total.
        JsonNode pastEnd = data(PAGE_KEY, "page", "999", "perPage", "5");
        assertThat(pastEnd.get("items").size()).isZero();
        assertThat(pastEnd.get("total").asInt()).isEqualTo(ROW_COUNT);
    }

    private void deployPage(String key, String filterField) throws Exception {
        StringBuilder options = new StringBuilder();
        for (int i = 1; i <= ROW_COUNT; i++) {
            if (i > 1) {
                options.append(',');
            }
            String name = i % 10 == 0 ? "Alpha " + i : String.format("Row %03d", i);
            options.append(String.format(
                    "{\"id\":%d,\"name\":\"%s\",\"code\":\"CODE-%03d\",\"amount\":%d}",
                    i, name, i, i * 10));
        }
        String filter = filterField == null ? "" : "\"filterField\":\"" + filterField + "\",";
        mockMvc.perform(as(post("/api/pages"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + key + "\",\"name\":\"Pagination\","
                                + filter
                                + "\"components\":[{\"id\":\"t\",\"type\":\"datatable\","
                                + filter
                                + "\"datasource\":{\"type\":\"static\",\"options\":["
                                + options + "]}"
                                + ",\"columns\":[{\"field\":\"id\",\"label\":\"Id\"},"
                                + "{\"field\":\"name\",\"label\":\"Name\"},"
                                + "{\"field\":\"code\",\"label\":\"Code\"},"
                                + "{\"field\":\"amount\",\"label\":\"Amount\"}]}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value(key));
    }

    private JsonNode data(String key, String... params) throws Exception {
        var request = as(get("/api/pages/" + key + "/data"));
        for (int i = 0; i < params.length; i += 2) {
            request = request.param(params[i], params[i + 1]);
        }
        String body = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private List<Integer> ids(JsonNode data) {
        List<Integer> ids = new ArrayList<>();
        data.get("items").forEach(item -> ids.add(item.get("id").asInt()));
        return ids;
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B builder) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", TENANT)
                .header("X-Groups", "access-forms,access-modeling-write");
    }
}
