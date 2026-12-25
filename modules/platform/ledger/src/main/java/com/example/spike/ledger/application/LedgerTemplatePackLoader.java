package com.example.spike.ledger.application;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.example.spike.ledger.api.LedgerApi.ClosingRule;
import com.example.spike.ledger.api.LedgerApi.Side;
import com.example.spike.ledger.api.LedgerException;
import com.example.spike.ledger.domain.JournalValidator;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Nạp gói template sổ cái từ classpath
 * ({@code ledger-templates/<packKey>.json}). Core business-blind:
 * hệ tài khoản/dimension/luật kết chuyển của một chế độ kế toán
 * (vd TT133/TT99) nằm trong dữ liệu gói, không nằm trong code.
 * Gói hỏng/thiếu trường bị chặn fail-closed, không áp một phần.
 */
@Component
public class LedgerTemplatePackLoader {

    public record PackAccount(String accountKey, String name, Side normalSide) {
    }

    public record PackDimension(String dimensionKey, String name,
                                boolean requiredOnPost, boolean sensitive) {
    }

    public record Pack(String packKey, String name, String functionalCurrency,
                       List<PackAccount> accounts,
                       List<PackDimension> dimensions,
                       List<ClosingRule> closingRules) {
    }

    private final ObjectMapper mapper = new ObjectMapper();

    public Pack load(String packKey) {
        JournalValidator.requireKey(packKey, "Gói template");
        String path = "/ledger-templates/" + packKey + ".json";
        try (InputStream in = getClass().getResourceAsStream(path)) {
            if (in == null) {
                throw LedgerException.notFound("gói template " + packKey);
            }
            JsonNode root = mapper.readTree(in);
            String functional = text(root, "functionalCurrency");
            if (functional == null
                    || !JournalValidator.CURRENCY.matcher(functional)
                            .matches()) {
                throw LedgerException.validation(
                        "Gói template thiếu functionalCurrency hợp lệ");
            }
            List<PackAccount> accounts = new ArrayList<>();
            for (JsonNode node : root.path("accounts")) {
                String key = text(node, "accountKey");
                String name = text(node, "name");
                JournalValidator.requireKey(key, "Tài khoản");
                JournalValidator.requireText(name, "Tên tài khoản", 512);
                accounts.add(new PackAccount(key, name,
                        Side.valueOf(text(node, "normalSide"))));
            }
            List<PackDimension> dimensions = new ArrayList<>();
            for (JsonNode node : root.path("dimensions")) {
                String key = text(node, "dimensionKey");
                String name = text(node, "name");
                JournalValidator.requireKey(key, "Dimension");
                JournalValidator.requireText(name, "Tên dimension", 512);
                dimensions.add(new PackDimension(key, name,
                        node.path("requiredOnPost").asBoolean(false),
                        node.path("sensitive").asBoolean(false)));
            }
            List<ClosingRule> rules = new ArrayList<>();
            for (JsonNode node : root.path("closingRules")) {
                String source = text(node, "sourceAccountKey");
                String clearing = text(node, "clearingAccountKey");
                String dimension = text(node, "dimensionKey");
                JournalValidator.requireKey(source, "Tài khoản nguồn");
                JournalValidator.requireKey(clearing, "Tài khoản kết chuyển");
                if (dimension != null) {
                    JournalValidator.requireKey(dimension, "Dimension");
                }
                rules.add(new ClosingRule(source, clearing, dimension));
            }
            if (accounts.isEmpty()) {
                throw LedgerException.validation(
                        "Gói template không có tài khoản");
            }
            return new Pack(packKey, text(root, "name"), functional,
                    List.copyOf(accounts), List.copyOf(dimensions),
                    List.copyOf(rules));
        } catch (IOException | IllegalArgumentException ex) {
            throw LedgerException.validation(
                    "Gói template không đọc được: " + packKey);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank()
                ? value.asString() : null;
    }
}
