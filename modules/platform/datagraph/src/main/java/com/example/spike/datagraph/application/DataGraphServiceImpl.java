package com.example.spike.datagraph.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.datagraph.api.DataGraphException;
import com.example.spike.datagraph.api.DataGraphModels.CreateGraph;
import com.example.spike.datagraph.api.DataGraphModels.CreateSnapshot;
import com.example.spike.datagraph.api.DataGraphModels.CreateVersion;
import com.example.spike.datagraph.api.DataGraphModels.EdgeChange;
import com.example.spike.datagraph.api.DataGraphModels.ExplosionLine;
import com.example.spike.datagraph.api.DataGraphModels.ExplosionResult;
import com.example.spike.datagraph.api.DataGraphModels.GraphDef;
import com.example.spike.datagraph.api.DataGraphModels.GraphEdge;
import com.example.spike.datagraph.api.DataGraphModels.GraphNode;
import com.example.spike.datagraph.api.DataGraphModels.GraphSnapshot;
import com.example.spike.datagraph.api.DataGraphModels.GraphVersion;
import com.example.spike.datagraph.api.DataGraphModels.ImpactResult;
import com.example.spike.datagraph.api.DataGraphModels.PickerNode;
import com.example.spike.datagraph.api.DataGraphModels.PickerResult;
import com.example.spike.datagraph.api.DataGraphModels.Sensitivity;
import com.example.spike.datagraph.api.DataGraphModels.UpsertNode;
import com.example.spike.datagraph.api.DataGraphModels.VersionStatus;
import com.example.spike.datagraph.api.DataGraphModels.WhereUsedLine;
import com.example.spike.datagraph.api.DataGraphModels.WhereUsedResult;
import com.example.spike.datagraph.api.DataGraphService;
import com.example.spike.datagraph.api.ErrorCodes;
import com.example.spike.datagraph.domain.GraphTraversal;

import tools.jackson.databind.ObjectMapper;

/**
 * Use-case datagraph: version theo node cha, published bất biến,
 * effective-range không chồng lấn (fail-closed khi publish),
 * explosion resolve version hiệu lực từng cấp, where-used ngược,
 * snapshot pin + hash, impact diff cạnh + tổ tiên. Node restricted
 * bị mask trừ khi caller chứng minh quyền sensitive.
 */
@Service
public class DataGraphServiceImpl implements DataGraphService {

    private static final Pattern KEY_PATTERN =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    private static final Pattern UNIT_PATTERN =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._/-]{0,31}");
    private static final BigDecimal MAX_LOSS_PERCENT =
            new BigDecimal("1000");
    private static final String MASK = "•••";

    private final DataGraphRepository repository;
    private final AuditTrail auditTrail;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DataGraphServiceImpl(DataGraphRepository repository,
                                AuditTrail auditTrail) {
        this.repository = repository;
        this.auditTrail = auditTrail;
    }

    // ---- graph def ----

    @Override
    @Transactional
    public GraphDef createGraph(String tenantId, String actor,
                                CreateGraph command) {
        requireKey(command.key(), "key");
        requireText(command.name(), "name");
        requireKey(command.relationType(), "relationType");
        if (repository.findGraph(tenantId, command.key()).isPresent()) {
            throw new DataGraphException(ErrorCodes.CONFLICT, 409,
                    "Graph đã tồn tại: " + command.key());
        }
        GraphDef def = new GraphDef(tenantId, command.key(),
                command.name().trim(), command.relationType(),
                blankToNull(command.nodeType()),
                command.acyclic() == null || command.acyclic(),
                Instant.now(), actor);
        repository.insertGraph(def);
        audit(tenantId, actor, "datagraph.graph.create", def.key());
        return def;
    }

    @Override
    public List<GraphDef> listGraphs(String tenantId) {
        return repository.listGraphs(tenantId);
    }

    @Override
    public GraphDef getGraph(String tenantId, String graphKey) {
        return repository.findGraph(tenantId, graphKey)
                .orElseThrow(() -> notFound(graphKey));
    }

    // ---- nodes ----

    @Override
    @Transactional
    public GraphNode upsertNode(String tenantId, String actor,
                                String graphKey, UpsertNode command,
                                boolean canViewSensitive) {
        GraphDef def = getGraph(tenantId, graphKey);
        requireKey(command.nodeKey(), "nodeKey");
        requireText(command.label(), "label");
        if (command.label().length() > DataGraphLimits.MAX_LABEL_LENGTH) {
            throw validation("label quá dài");
        }
        Map<String, String> attributes = command.attributes() == null
                ? Map.of() : Map.copyOf(command.attributes());
        if (attributes.size() > DataGraphLimits.MAX_ATTRIBUTES) {
            throw validation("quá nhiều attributes");
        }
        List<GraphNode> existing = repository.listNodes(tenantId, graphKey);
        boolean isNew = existing.stream().noneMatch(
                n -> n.nodeKey().equals(command.nodeKey()));
        if (isNew && existing.size() >= DataGraphLimits.MAX_NODES_PER_GRAPH) {
            throw new DataGraphException(ErrorCodes.LIMIT, 422,
                    "Graph đã chạm giới hạn số node");
        }
        GraphNode node = new GraphNode(graphKey, command.nodeKey(),
                command.label().trim(),
                command.nodeType() != null ? command.nodeType()
                        : def.nodeType(),
                command.sensitivity() == null ? Sensitivity.NORMAL
                        : command.sensitivity(),
                attributes, false);
        repository.upsertNode(tenantId, node);
        audit(tenantId, actor, "datagraph.node.upsert",
                graphKey + "/" + node.nodeKey());
        return mask(node, canViewSensitive);
    }

    @Override
    public List<GraphNode> listNodes(String tenantId, String graphKey,
                                     String query, int limit,
                                     boolean canViewSensitive) {
        getGraph(tenantId, graphKey);
        int cap = Math.max(1, Math.min(limit, 500));
        String q = query == null ? "" : query.trim().toLowerCase();
        return repository.listNodes(tenantId, graphKey).stream()
                .map(n -> mask(n, canViewSensitive))
                .filter(n -> q.isEmpty()
                        || n.nodeKey().toLowerCase().contains(q)
                        || n.label().toLowerCase().contains(q))
                .limit(cap)
                .toList();
    }

    // ---- versions ----

    @Override
    @Transactional
    public GraphVersion createVersion(String tenantId, String actor,
                                      String graphKey,
                                      CreateVersion command) {
        GraphDef def = getGraph(tenantId, graphKey);
        requireKey(command.parentNodeKey(), "parentNodeKey");
        if (command.effectiveFrom() == null) {
            throw validation("effectiveFrom bắt buộc");
        }
        if (command.effectiveTo() != null
                && command.effectiveTo().isBefore(command.effectiveFrom())) {
            throw validation("effectiveTo trước effectiveFrom");
        }
        List<GraphEdge> edges = command.edges() == null
                ? List.of() : command.edges();
        if (edges.size() > DataGraphLimits.MAX_EDGES_PER_VERSION) {
            throw new DataGraphException(ErrorCodes.LIMIT, 422,
                    "Version vượt giới hạn số cạnh");
        }
        Map<String, GraphNode> nodes = nodeMap(tenantId, graphKey);
        requireNode(nodes, command.parentNodeKey());
        List<GraphEdge> normalized = new ArrayList<>();
        java.util.Set<String> seenChildren = new java.util.HashSet<>();
        int order = 0;
        for (GraphEdge edge : edges) {
            requireNode(nodes, edge.childNodeKey());
            if (edge.childNodeKey().equals(command.parentNodeKey())) {
                throw new DataGraphException(ErrorCodes.CYCLE, 422,
                        "Node không thể là con của chính nó");
            }
            // Cạnh có kiểu: cùng node con được phép nhiều cạnh nếu
            // khác edgeType (ví dụ cấu thành và phụ phẩm); trùng cả
            // con lẫn kiểu mới là trùng.
            String edgeType = blankToNull(edge.edgeType());
            if (edgeType != null) {
                requireKey(edgeType, "edgeType");
            }
            if (!seenChildren.add(edge.childNodeKey() + "|"
                    + (edgeType == null ? "" : edgeType))) {
                throw validation("Cạnh trùng tới node con: "
                        + edge.childNodeKey());
            }
            BigDecimal quantity = edge.quantity() == null
                    ? BigDecimal.ONE : edge.quantity();
            BigDecimal factor = edge.factor() == null
                    ? BigDecimal.ONE : edge.factor();
            if (quantity.signum() <= 0 || factor.signum() <= 0) {
                throw validation("quantity/factor phải dương");
            }
            String unit = blankToNull(edge.unit());
            if (unit != null && !UNIT_PATTERN.matcher(unit).matches()) {
                throw validation("unit không hợp lệ: " + unit);
            }
            BigDecimal unitFactor = edge.unitFactorOrDefault();
            if (unitFactor.signum() <= 0) {
                throw validation("unitFactor phải dương");
            }
            if (unit == null
                    && unitFactor.compareTo(BigDecimal.ONE) != 0) {
                throw validation("unitFactor khác 1 phải khai unit "
                        + "(không quy đổi đơn vị ngầm)");
            }
            BigDecimal lossPercent = edge.lossPercentOrDefault();
            if (lossPercent.signum() < 0
                    || lossPercent.compareTo(MAX_LOSS_PERCENT) > 0) {
                throw validation("lossPercent phải trong [0, 1000]");
            }
            normalized.add(new GraphEdge(command.parentNodeKey(),
                    edge.childNodeKey(), quantity, factor,
                    edge.sortOrder() != null && edge.sortOrder() != 0
                            ? edge.sortOrder() : order,
                    edgeType, unit, unitFactor, lossPercent));
            order++;
        }
        List<GraphVersion> versions =
                repository.listVersions(tenantId, graphKey);
        if (versions.size() >= DataGraphLimits.MAX_VERSIONS_PER_GRAPH) {
            throw new DataGraphException(ErrorCodes.LIMIT, 422,
                    "Graph đã chạm giới hạn số version");
        }
        if (def.acyclic()) {
            // Chu trình xét trên hợp của mọi version published cộng
            // version ứng viên (thay cấu trúc hiện hành của node cha).
            Map<String, List<GraphEdge>> adjacency = new HashMap<>();
            for (GraphVersion v : versions) {
                if (v.status() == VersionStatus.PUBLISHED
                        && !v.parentNodeKey()
                                .equals(command.parentNodeKey())) {
                    adjacency.put(v.parentNodeKey(), v.edges());
                }
            }
            adjacency.put(command.parentNodeKey(),
                    List.copyOf(normalized));
            List<String> cycle = GraphTraversal.findCycle(adjacency,
                    DataGraphLimits.MAX_NODES_PER_GRAPH);
            if (!cycle.isEmpty()) {
                throw new DataGraphException(ErrorCodes.CYCLE, 422,
                        "Cấu trúc tạo chu trình: "
                                + String.join(" -> ", cycle));
            }
        }
        int nextNo = versions.stream()
                .filter(v -> v.parentNodeKey()
                        .equals(command.parentNodeKey()))
                .mapToInt(GraphVersion::versionNo).max().orElse(0) + 1;
        GraphVersion version = new GraphVersion(
                UUID.randomUUID().toString(), graphKey,
                command.parentNodeKey(), nextNo, VersionStatus.DRAFT,
                command.effectiveFrom(), command.effectiveTo(),
                List.copyOf(normalized),
                hashEdges(normalized), actor, Instant.now(), null);
        repository.insertVersion(tenantId, version);
        audit(tenantId, actor, "datagraph.version.create",
                graphKey + "/" + command.parentNodeKey()
                        + "/v" + nextNo);
        return version;
    }

    @Override
    public List<GraphVersion> listVersions(String tenantId,
                                           String graphKey,
                                           String parentNodeKey) {
        getGraph(tenantId, graphKey);
        return repository.listVersions(tenantId, graphKey).stream()
                .filter(v -> parentNodeKey == null
                        || parentNodeKey.isBlank()
                        || v.parentNodeKey().equals(parentNodeKey))
                .sorted(Comparator
                        .comparing(GraphVersion::parentNodeKey)
                        .thenComparingInt(GraphVersion::versionNo))
                .toList();
    }

    @Override
    @Transactional
    public GraphVersion publishVersion(String tenantId, String actor,
                                       String graphKey,
                                       String versionId) {
        getGraph(tenantId, graphKey);
        GraphVersion version = repository
                .findVersion(tenantId, graphKey, versionId)
                .orElseThrow(() -> notFound(versionId));
        if (version.status() != VersionStatus.DRAFT) {
            throw new DataGraphException(ErrorCodes.IMMUTABLE, 409,
                    "Chỉ publish được version nháp; version đã "
                            + "published là bất biến");
        }
        for (GraphVersion other : repository.listVersions(tenantId,
                graphKey)) {
            if (other.status() == VersionStatus.PUBLISHED
                    && other.parentNodeKey()
                            .equals(version.parentNodeKey())
                    && rangesOverlap(version.effectiveFrom(),
                            version.effectiveTo(),
                            other.effectiveFrom(),
                            other.effectiveTo())) {
                throw new DataGraphException(ErrorCodes.OVERLAP, 409,
                        "Khoảng hiệu lực chồng lấn version "
                                + other.versionNo()
                                + " của cùng node cha");
            }
        }
        GraphVersion published = new GraphVersion(version.id(),
                version.graphKey(), version.parentNodeKey(),
                version.versionNo(), VersionStatus.PUBLISHED,
                version.effectiveFrom(), version.effectiveTo(),
                version.edges(), version.contentHash(),
                version.createdBy(), version.createdAt(), Instant.now());
        repository.updateVersionStatus(tenantId, published);
        audit(tenantId, actor, "datagraph.version.publish",
                graphKey + "/" + version.parentNodeKey()
                        + "/v" + version.versionNo());
        return published;
    }

    // ---- traversal ----

    @Override
    public ExplosionResult explode(String tenantId, String graphKey,
                                   String rootNodeKey, LocalDate asOf,
                                   BigDecimal quantity,
                                   Integer maxDepth, Integer maxNodes,
                                   boolean canViewSensitive) {
        GraphDef def = getGraph(tenantId, graphKey);
        Map<String, GraphNode> nodes = nodeMap(tenantId, graphKey);
        requireNode(nodes, rootNodeKey);
        LocalDate date = asOf == null ? LocalDate.now() : asOf;
        BigDecimal qty = quantity == null ? BigDecimal.ONE : quantity;
        if (qty.signum() <= 0) {
            throw validation("quantity phải dương");
        }
        Resolved resolved = resolve(tenantId, graphKey, date);
        int depth = DataGraphLimits.clampDepth(maxDepth);
        int cap = DataGraphLimits.clampNodes(maxNodes);
        GraphTraversal.Result result = GraphTraversal.explode(
                rootNodeKey, qty, resolved.childrenOf(),
                resolved.versionOf(), depth, cap);
        if (def.acyclic() && !result.cyclePaths().isEmpty()) {
            throw new DataGraphException(ErrorCodes.CYCLE, 422,
                    "Dữ liệu published chứa chu trình: " + String.join(
                            " -> ", result.cyclePaths().get(0)));
        }
        List<ExplosionLine> lines = result.steps().stream()
                .map(step -> {
                    GraphNode node = nodes.get(step.nodeKey());
                    boolean masked = isMasked(node, canViewSensitive);
                    return new ExplosionLine(step.nodeKey(),
                            masked ? MASK : labelOf(node),
                            node == null ? null : node.nodeType(),
                            step.level(), step.path(),
                            step.quantityPer(),
                            step.cumulativeQuantity(), step.versionNo(),
                            step.leaf(), masked, step.edgeType(),
                            baseUnitOf(node, step.unit()),
                            step.lossPercent());
                })
                .toList();
        // Totals cộng theo node + đơn vị gốc: không cộng lẫn UOM
        // (cumulative đã quy về đơn vị gốc qua unitFactor).
        Map<String, BigDecimal> totals = new LinkedHashMap<>();
        for (ExplosionLine line : lines) {
            String key = line.unit() == null ? line.nodeKey()
                    : line.nodeKey() + "|" + line.unit();
            totals.merge(key, line.cumulativeQuantity(),
                    BigDecimal::add);
        }
        return new ExplosionResult(graphKey, rootNodeKey, date, qty,
                lines, Map.copyOf(totals), result.truncated(), depth,
                cap);
    }

    @Override
    public WhereUsedResult whereUsed(String tenantId, String graphKey,
                                     String nodeKey, LocalDate asOf,
                                     Integer maxDepth, Integer maxNodes,
                                     boolean canViewSensitive) {
        getGraph(tenantId, graphKey);
        Map<String, GraphNode> nodes = nodeMap(tenantId, graphKey);
        requireNode(nodes, nodeKey);
        LocalDate date = asOf == null ? LocalDate.now() : asOf;
        Resolved resolved = resolve(tenantId, graphKey, date);
        GraphTraversal.Result result = GraphTraversal.whereUsed(
                nodeKey, resolved.parentsOf(), resolved.versionOf(),
                DataGraphLimits.clampDepth(maxDepth),
                DataGraphLimits.clampNodes(maxNodes));
        List<WhereUsedLine> lines = result.steps().stream()
                .map(step -> {
                    GraphNode node = nodes.get(step.nodeKey());
                    boolean masked = isMasked(node, canViewSensitive);
                    return new WhereUsedLine(step.nodeKey(),
                            masked ? MASK : labelOf(node), step.level(),
                            step.path(), step.cumulativeQuantity(),
                            step.versionNo(), masked, step.edgeType(),
                            step.unit(), step.lossPercent());
                })
                .toList();
        return new WhereUsedResult(graphKey, nodeKey, date, lines,
                result.truncated());
    }

    @Override
    public PickerResult picker(String tenantId, String graphKey,
                               String rootNodeKey, LocalDate asOf,
                               Integer maxDepth, Integer maxNodes,
                               boolean canViewSensitive) {
        GraphDef def = getGraph(tenantId, graphKey);
        ExplosionResult explosion = explode(tenantId, graphKey,
                rootNodeKey, asOf, BigDecimal.ONE, maxDepth, maxNodes,
                canViewSensitive);
        // Dựng cây lồng từ các dòng phẳng theo đường đi.
        Map<String, PickerNode> byPath = new LinkedHashMap<>();
        PickerNode root = null;
        for (ExplosionLine line : explosion.lines()) {
            PickerNode node = new PickerNode(line.nodeKey(),
                    line.label(), line.cumulativeQuantity(),
                    line.versionNo(), line.masked(),
                    new ArrayList<>());
            String pathKey = String.join("/", line.path());
            byPath.put(pathKey, node);
            if (line.level() == 0) {
                root = node;
            } else {
                String parentPath = String.join("/", line.path()
                        .subList(0, line.path().size() - 1));
                PickerNode parent = byPath.get(parentPath);
                if (parent != null) {
                    parent.children().add(node);
                }
            }
        }
        return new PickerResult(graphKey, def.relationType(),
                rootNodeKey, explosion.asOf(), root,
                explosion.truncated());
    }

    // ---- snapshot / impact ----

    @Override
    @Transactional
    public GraphSnapshot createSnapshot(String tenantId, String actor,
                                        String graphKey,
                                        CreateSnapshot command,
                                        boolean canViewSensitive) {
        ExplosionResult explosion = explode(tenantId, graphKey,
                command.rootNodeKey(), command.asOf(),
                command.quantity(), null, null, canViewSensitive);
        String payload;
        try {
            payload = objectMapper.writeValueAsString(explosion);
        } catch (Exception e) {
            throw new DataGraphException(ErrorCodes.VALIDATION, 422,
                    "Không đóng gói được snapshot");
        }
        GraphSnapshot snapshot = new GraphSnapshot(
                UUID.randomUUID().toString(), graphKey,
                command.rootNodeKey(), explosion.asOf(),
                explosion.rootQuantity(),
                blankToNull(command.consumerRef()), explosion,
                sha256(payload), actor, Instant.now());
        repository.insertSnapshot(tenantId, snapshot, payload);
        audit(tenantId, actor, "datagraph.snapshot.create",
                graphKey + "/" + command.rootNodeKey());
        return snapshot;
    }

    @Override
    public GraphSnapshot getSnapshot(String tenantId, String graphKey,
                                     String snapshotId) {
        getGraph(tenantId, graphKey);
        var stored = repository.findSnapshot(tenantId, graphKey,
                snapshotId).orElseThrow(() -> notFound(snapshotId));
        if (!sha256(stored.payloadJson())
                .equals(stored.snapshot().contentHash())) {
            throw new DataGraphException(ErrorCodes.CONFLICT, 409,
                    "Snapshot không khớp hash nội dung");
        }
        return stored.snapshot();
    }

    @Override
    public List<GraphSnapshot> listSnapshots(String tenantId,
                                             String graphKey,
                                             String consumerRef) {
        getGraph(tenantId, graphKey);
        return repository.listSnapshots(tenantId, graphKey,
                        blankToNull(consumerRef)).stream()
                .map(stored -> {
                    if (!sha256(stored.payloadJson()).equals(
                            stored.snapshot().contentHash())) {
                        throw new DataGraphException(
                                ErrorCodes.CONFLICT, 409,
                                "Snapshot không khớp hash nội dung");
                    }
                    return stored.snapshot();
                })
                .toList();
    }

    @Override
    public ImpactResult impact(String tenantId, String graphKey,
                               String versionId,
                               boolean canViewSensitive) {
        getGraph(tenantId, graphKey);
        GraphVersion candidate = repository
                .findVersion(tenantId, graphKey, versionId)
                .orElseThrow(() -> notFound(versionId));
        List<GraphVersion> versions =
                repository.listVersions(tenantId, graphKey);
        GraphVersion current = versions.stream()
                .filter(v -> v.status() == VersionStatus.PUBLISHED
                        && v.parentNodeKey()
                                .equals(candidate.parentNodeKey())
                        && !v.id().equals(candidate.id()))
                .max(Comparator.comparing(GraphVersion::effectiveFrom)
                        .thenComparingInt(GraphVersion::versionNo))
                .orElse(null);
        Map<String, GraphEdge> before = edgesByChildType(current);
        Map<String, GraphEdge> after = edgesByChildType(candidate);
        List<EdgeChange> changes = new ArrayList<>();
        java.util.Set<String> children = new java.util.TreeSet<>();
        children.addAll(before.keySet());
        children.addAll(after.keySet());
        for (String key : children) {
            GraphEdge bEdge = before.get(key);
            GraphEdge aEdge = after.get(key);
            GraphEdge ref = aEdge != null ? aEdge : bEdge;
            BigDecimal b = bEdge == null ? null
                    : bEdge.effectiveQuantity();
            BigDecimal a = aEdge == null ? null
                    : aEdge.effectiveQuantity();
            String edgeType = ref.edgeTypeOrDefault().isEmpty()
                    ? null : ref.edgeTypeOrDefault();
            if (b == null) {
                changes.add(new EdgeChange(ref.childNodeKey(),
                        "added", null, a, edgeType, ref.unit()));
            } else if (a == null) {
                changes.add(new EdgeChange(ref.childNodeKey(),
                        "removed", b, null, edgeType, ref.unit()));
            } else if (b.compareTo(a) != 0) {
                changes.add(new EdgeChange(ref.childNodeKey(),
                        "quantity", b, a, edgeType, ref.unit()));
            }
        }
        WhereUsedResult ancestors = whereUsed(tenantId, graphKey,
                candidate.parentNodeKey(), candidate.effectiveFrom(),
                null, null, canViewSensitive);
        List<String> affected = ancestors.lines().stream()
                .map(WhereUsedLine::ancestorNodeKey).distinct().toList();
        return new ImpactResult(graphKey, candidate.parentNodeKey(),
                current == null ? null : current.versionNo(),
                candidate.versionNo(), List.copyOf(changes), affected,
                ancestors.truncated());
    }

    // ---- helpers ----

    private record Resolved(Map<String, List<GraphEdge>> childrenOf,
                            Map<String, List<GraphEdge>> parentsOf,
                            Map<String, Integer> versionOf) {
    }

    /**
     * Resolve version published hiệu lực tại {@code asOf} cho từng
     * node cha. Overlap đã bị chặn khi publish nên tối đa một
     * version khớp; nếu dữ liệu cũ chồng lấn thì chọn versionNo cao
     * nhất một cách xác định thay vì ngẫu nhiên.
     */
    private Resolved resolve(String tenantId, String graphKey,
                             LocalDate asOf) {
        Map<String, GraphVersion> chosen = new HashMap<>();
        for (GraphVersion v : repository.listVersions(tenantId,
                graphKey)) {
            if (v.status() != VersionStatus.PUBLISHED) {
                continue;
            }
            if (asOf.isBefore(v.effectiveFrom())
                    || (v.effectiveTo() != null
                            && asOf.isAfter(v.effectiveTo()))) {
                continue;
            }
            chosen.merge(v.parentNodeKey(), v, (a, b) ->
                    a.versionNo() >= b.versionNo() ? a : b);
        }
        Map<String, List<GraphEdge>> childrenOf = new HashMap<>();
        Map<String, List<GraphEdge>> parentsOf = new HashMap<>();
        Map<String, Integer> versionOf = new HashMap<>();
        for (GraphVersion v : chosen.values()) {
            List<GraphEdge> edges = v.edges().stream()
                    .sorted(Comparator.comparingInt(GraphEdge::sortOrderOrDefault)
                            .thenComparing(GraphEdge::childNodeKey))
                    .toList();
            childrenOf.put(v.parentNodeKey(), edges);
            versionOf.put(v.parentNodeKey(), v.versionNo());
            for (GraphEdge edge : edges) {
                parentsOf.computeIfAbsent(edge.childNodeKey(),
                        k -> new ArrayList<>()).add(edge);
            }
        }
        parentsOf.values().forEach(list -> list.sort(
                Comparator.comparing(GraphEdge::parentNodeKey)));
        return new Resolved(childrenOf, parentsOf, versionOf);
    }

    private Map<String, GraphNode> nodeMap(String tenantId,
                                           String graphKey) {
        Map<String, GraphNode> map = new LinkedHashMap<>();
        for (GraphNode node : repository.listNodes(tenantId, graphKey)) {
            map.put(node.nodeKey(), node);
        }
        return map;
    }

    private static Map<String, GraphEdge> edgesByChildType(
            GraphVersion version) {
        Map<String, GraphEdge> map = new LinkedHashMap<>();
        if (version != null) {
            for (GraphEdge edge : version.edges()) {
                map.put(edge.childNodeKey() + "|"
                        + edge.edgeTypeOrDefault(), edge);
            }
        }
        return map;
    }

    /** Đơn vị gốc của node (attributes.unit) thắng đơn vị cạnh. */
    private static String baseUnitOf(GraphNode node, String edgeUnit) {
        if (node != null) {
            String unit = node.attributes().get("unit");
            if (unit != null && !unit.isBlank()) {
                return unit.trim();
            }
        }
        return edgeUnit;
    }

    private static boolean rangesOverlap(LocalDate fromA, LocalDate toA,
                                         LocalDate fromB,
                                         LocalDate toB) {
        LocalDate endA = toA == null ? LocalDate.MAX : toA;
        LocalDate endB = toB == null ? LocalDate.MAX : toB;
        return !fromA.isAfter(endB) && !fromB.isAfter(endA);
    }

    private static boolean isMasked(GraphNode node,
                                    boolean canViewSensitive) {
        return node != null
                && node.sensitivity() == Sensitivity.RESTRICTED
                && !canViewSensitive;
    }

    private static GraphNode mask(GraphNode node,
                                  boolean canViewSensitive) {
        if (!isMasked(node, canViewSensitive)) {
            return node;
        }
        return new GraphNode(node.graphKey(), node.nodeKey(), MASK,
                node.nodeType(), node.sensitivity(), Map.of(), true);
    }

    private static String labelOf(GraphNode node) {
        return node == null ? MASK : node.label();
    }

    private void audit(String tenantId, String actor, String action,
                       String resourceId) {
        try {
            auditTrail.record(AuditTrail.AuditEvent.user(tenantId,
                    AuditDefaults.BUSINESS, action, actor, "data-graph",
                    resourceId, "success", action)
                    .withContext(AuditTrail.Context.of("datagraph",
                            "design")));
        } catch (RuntimeException ignored) {
            // Audit không phá thao tác chính (hợp đồng AuditTrail).
        }
    }

    private static String hashEdges(List<GraphEdge> edges) {
        StringBuilder sb = new StringBuilder();
        edges.stream()
                .sorted(Comparator.comparing(GraphEdge::childNodeKey))
                .forEach(e -> sb.append(e.parentNodeKey()).append('>')
                        .append(e.childNodeKey()).append(':')
                        .append(e.edgeTypeOrDefault()).append(':')
                        .append(e.unit() == null ? "" : e.unit())
                        .append(':')
                        .append(e.effectiveQuantity()
                                .stripTrailingZeros().toPlainString())
                        .append(';'));
        return sha256(sb.toString());
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void requireNode(Map<String, GraphNode> nodes,
                                    String nodeKey) {
        requireKey(nodeKey, "nodeKey");
        if (!nodes.containsKey(nodeKey)) {
            throw new DataGraphException(ErrorCodes.NOT_FOUND, 404,
                    "Node không tồn tại trong graph: " + nodeKey);
        }
    }

    private static void requireKey(String value, String field) {
        if (value == null || !KEY_PATTERN.matcher(value).matches()) {
            throw validation(field + " không hợp lệ");
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw validation(field + " bắt buộc");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static DataGraphException validation(String message) {
        return new DataGraphException(ErrorCodes.VALIDATION, 422,
                message);
    }

    private static DataGraphException notFound(String id) {
        return new DataGraphException(ErrorCodes.NOT_FOUND, 404,
                "Không tìm thấy: " + Objects.toString(id, ""));
    }
}
