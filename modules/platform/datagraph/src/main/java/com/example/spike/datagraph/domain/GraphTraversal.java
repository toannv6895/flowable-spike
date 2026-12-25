package com.example.spike.datagraph.domain;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.datagraph.api.DataGraphModels.GraphEdge;

/**
 * Duyệt graph thuần (không framework): DFS iterative explicit-stack
 * nên graph sâu không tràn stack JVM; quantity tích lũy theo đường
 * đi (multiplicity giữ nguyên: node dùng ở hai nhánh xuất hiện hai
 * dòng, totals cộng cả hai). Cap độ sâu/số dòng ép tại đây, chạm
 * cap thì {@code truncated=true} thay vì chạy vô hạn (chống DoS).
 * Chu trình trên đường đi hiện tại bị cắt và báo qua
 * {@code cyclePaths} — caller quyết định fail hay hiển thị.
 */
public final class GraphTraversal {

    private GraphTraversal() {
    }

    /** Một bước duyệt: node, cấp, đường đi, quantity tích lũy. */
    public record Step(String nodeKey, int level, List<String> path,
                       BigDecimal quantityPer,
                       BigDecimal cumulativeQuantity,
                       Integer versionNo, boolean leaf,
                       String edgeType, String unit,
                       BigDecimal lossPercent) {
    }

    public record Result(List<Step> steps,
                         Map<String, BigDecimal> totals,
                         boolean truncated,
                         List<List<String>> cyclePaths) {
    }

    private record Frame(String nodeKey, int level, List<String> path,
                         BigDecimal quantityPer,
                         BigDecimal cumulative, Integer versionNo,
                         boolean expanded, String edgeType,
                         String unit, BigDecimal lossPercent) {

        Frame(String nodeKey, int level, List<String> path,
              BigDecimal quantityPer, BigDecimal cumulative,
              Integer versionNo, boolean expanded) {
            this(nodeKey, level, path, quantityPer, cumulative,
                    versionNo, expanded, null, null, null);
        }
    }

    /** Khoá totals: tách theo đơn vị để không cộng lẫn UOM. */
    static String totalsKey(String nodeKey, String unit) {
        return unit == null || unit.isBlank()
                ? nodeKey : nodeKey + "|" + unit.trim();
    }

    /**
     * Explosion xuôi từ root. {@code childrenOf} là adjacency đã
     * resolve version hiệu lực; {@code versionOf} cho versionNo của
     * node cha đã dùng để sinh các con của nó.
     */
    public static Result explode(String root, BigDecimal rootQuantity,
                                 Map<String, List<GraphEdge>> childrenOf,
                                 Map<String, Integer> versionOf,
                                 int maxDepth, int maxNodes) {
        List<Step> steps = new ArrayList<>();
        Map<String, BigDecimal> totals = new LinkedHashMap<>();
        List<List<String>> cycles = new ArrayList<>();
        boolean truncated = false;
        Deque<Frame> stack = new ArrayDeque<>();
        BigDecimal qty = rootQuantity == null
                ? BigDecimal.ONE : rootQuantity;
        stack.push(new Frame(root, 0, List.of(root), qty, qty,
                versionOf.get(root), false));
        while (!stack.isEmpty()) {
            Frame frame = stack.pop();
            List<GraphEdge> children = childrenOf.getOrDefault(
                    frame.nodeKey(), List.of());
            boolean leaf = children.isEmpty() || frame.level() >= maxDepth;
            if (steps.size() >= maxNodes) {
                truncated = true;
                break;
            }
            steps.add(new Step(frame.nodeKey(), frame.level(),
                    frame.path(), frame.quantityPer(), frame.cumulative(),
                    frame.versionNo(), leaf, frame.edgeType(),
                    frame.unit(), frame.lossPercent()));
            totals.merge(totalsKey(frame.nodeKey(), frame.unit()),
                    frame.cumulative(), BigDecimal::add);
            if (frame.level() >= maxDepth) {
                if (!children.isEmpty()) {
                    truncated = true;
                }
                continue;
            }
            // Đẩy ngược để giữ thứ tự sortOrder khi pop.
            for (int i = children.size() - 1; i >= 0; i--) {
                GraphEdge edge = children.get(i);
                String child = edge.childNodeKey();
                if (frame.path().contains(child)) {
                    List<String> cycle = new ArrayList<>(frame.path());
                    cycle.add(child);
                    cycles.add(List.copyOf(cycle));
                    continue;
                }
                List<String> path = new ArrayList<>(frame.path());
                path.add(child);
                BigDecimal per = edge.effectiveQuantity();
                stack.push(new Frame(child, frame.level() + 1,
                        List.copyOf(path), per,
                        frame.cumulative().multiply(per),
                        versionOf.get(child), false,
                        edge.edgeTypeOrDefault().isEmpty()
                                ? null : edge.edgeTypeOrDefault(),
                        edge.unit(),
                        edge.lossPercentOrDefault()));
            }
        }
        return new Result(List.copyOf(steps), Map.copyOf(totals),
                truncated, List.copyOf(cycles));
    }

    /**
     * Where-used: duyệt ngược từ node đích lên mọi tổ tiên. Đường đi
     * trả về theo chiều tổ tiên -> ... -> node đích để đọc tự nhiên.
     */
    public static Result whereUsed(String target,
                                   Map<String, List<GraphEdge>> parentsOf,
                                   Map<String, Integer> versionOf,
                                   int maxDepth, int maxNodes) {
        List<Step> steps = new ArrayList<>();
        List<List<String>> cycles = new ArrayList<>();
        boolean truncated = false;
        Deque<Frame> stack = new ArrayDeque<>();
        stack.push(new Frame(target, 0, List.of(target), BigDecimal.ONE,
                BigDecimal.ONE, versionOf.get(target), false));
        while (!stack.isEmpty()) {
            Frame frame = stack.pop();
            List<GraphEdge> parents = parentsOf.getOrDefault(
                    frame.nodeKey(), List.of());
            if (frame.level() > 0) {
                if (steps.size() >= maxNodes) {
                    truncated = true;
                    break;
                }
                List<String> path = new ArrayList<>(frame.path());
                java.util.Collections.reverse(path);
                steps.add(new Step(frame.nodeKey(), frame.level(),
                        List.copyOf(path), frame.quantityPer(),
                        frame.cumulative(), frame.versionNo(),
                        parents.isEmpty(), frame.edgeType(),
                        frame.unit(), frame.lossPercent()));
            }
            if (frame.level() >= maxDepth) {
                if (!parents.isEmpty() && frame.level() > 0) {
                    truncated = true;
                }
                continue;
            }
            for (int i = parents.size() - 1; i >= 0; i--) {
                GraphEdge edge = parents.get(i);
                String parent = edge.parentNodeKey();
                if (frame.path().contains(parent)) {
                    List<String> cycle = new ArrayList<>(frame.path());
                    cycle.add(parent);
                    cycles.add(List.copyOf(cycle));
                    continue;
                }
                List<String> path = new ArrayList<>(frame.path());
                path.add(parent);
                BigDecimal per = edge.effectiveQuantity();
                stack.push(new Frame(parent, frame.level() + 1,
                        List.copyOf(path), per,
                        frame.cumulative().multiply(per),
                        versionOf.get(parent), false,
                        edge.edgeTypeOrDefault().isEmpty()
                                ? null : edge.edgeTypeOrDefault(),
                        edge.unit(),
                        edge.lossPercentOrDefault()));
            }
        }
        return new Result(List.copyOf(steps), Map.of(), truncated,
                List.copyOf(cycles));
    }

    /**
     * Kiểm tra chu trình trên adjacency đầy đủ (mọi version published
     * + version ứng viên): trả một chu trình mẫu nếu có. Iterative
     * three-color DFS, cap số node để không chạy vô hạn.
     */
    public static List<String> findCycle(
            Map<String, List<GraphEdge>> childrenOf, int maxNodes) {
        Set<String> white = new java.util.LinkedHashSet<>(
                childrenOf.keySet());
        Set<String> gray = new java.util.HashSet<>();
        Set<String> black = new java.util.HashSet<>();
        int visited = 0;
        for (String start : new ArrayList<>(white)) {
            if (black.contains(start)) {
                continue;
            }
            Deque<Frame> stack = new ArrayDeque<>();
            stack.push(new Frame(start, 0, List.of(start),
                    BigDecimal.ONE, BigDecimal.ONE, null, false));
            while (!stack.isEmpty()) {
                Frame frame = stack.pop();
                String node = frame.nodeKey();
                if (frame.expanded()) {
                    gray.remove(node);
                    black.add(node);
                    continue;
                }
                if (black.contains(node)) {
                    continue;
                }
                if (++visited > maxNodes) {
                    return List.of();
                }
                gray.add(node);
                stack.push(new Frame(node, frame.level(), frame.path(),
                        BigDecimal.ONE, BigDecimal.ONE, null, true));
                for (GraphEdge edge : childrenOf.getOrDefault(node,
                        List.of())) {
                    String child = edge.childNodeKey();
                    if (gray.contains(child)) {
                        List<String> cycle =
                                new ArrayList<>(frame.path());
                        cycle.add(child);
                        return List.copyOf(cycle);
                    }
                    if (!black.contains(child)) {
                        List<String> path =
                                new ArrayList<>(frame.path());
                        path.add(child);
                        stack.push(new Frame(child, frame.level() + 1,
                                List.copyOf(path), BigDecimal.ONE,
                                BigDecimal.ONE, null, false));
                    }
                }
            }
        }
        return List.of();
    }
}
