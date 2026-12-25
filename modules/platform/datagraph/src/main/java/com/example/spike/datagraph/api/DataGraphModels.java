package com.example.spike.datagraph.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Vocabulary graph dữ liệu generic (business-blind): graph có kiểu
 * quan hệ, node có kiểu, version cấu trúc theo từng node cha với
 * effective-date, cạnh mang quantity/factor. Không khái niệm
 * BOM/routing/org/account nào trong hợp đồng này.
 */
public final class DataGraphModels {

    private DataGraphModels() {
    }

    public enum VersionStatus { DRAFT, PUBLISHED, RETIRED }

    public enum Sensitivity { NORMAL, RESTRICTED }

    /** Định nghĩa graph trong một tenant. */
    public record GraphDef(String tenantId, String key, String name,
                           String relationType, String nodeType,
                           boolean acyclic, Instant createdAt,
                           String createdBy) {
    }

    public record CreateGraph(String key, String name,
                              String relationType, String nodeType,
                              Boolean acyclic) {
    }

    /** Node có kiểu; attributes là map phẳng chuỗi (đã mask nếu cần). */
    public record GraphNode(String graphKey, String nodeKey, String label,
                            String nodeType, Sensitivity sensitivity,
                            Map<String, String> attributes,
                            boolean masked) {
    }

    public record UpsertNode(String nodeKey, String label,
                             String nodeType, Sensitivity sensitivity,
                             Map<String, String> attributes) {
    }

    /**
     * Cạnh cha -> con trong một version; quantity/factor dương.
     * Cạnh có kiểu ({@code edgeType}: phân loại quan hệ của cạnh,
     * ví dụ cấu thành/phụ phẩm ở lớp ứng dụng — core không biết
     * nghĩa), đơn vị đo {@code unit} của quantity kèm
     * {@code unitFactor} quy về đơn vị gốc của node con, và
     * {@code lossPercent} phần trăm hao hụt cộng thêm khi tính nhu
     * cầu gộp: gộp = quantity × factor × unitFactor
     * × (1 + lossPercent/100). Thiếu unitFactor khi có unit thì
     * mặc định 1; unitFactor khác 1 mà không khai unit bị từ chối
     * ở service (fail-closed, không quy đổi ngầm).
     */
    public record GraphEdge(String parentNodeKey, String childNodeKey,
                            BigDecimal quantity, BigDecimal factor,
                            Integer sortOrder, String edgeType,
                            String unit, BigDecimal unitFactor,
                            BigDecimal lossPercent) {

        /** Cạnh đơn giản không kiểu/đơn vị/hao hụt (tương thích cũ). */
        public GraphEdge(String parentNodeKey, String childNodeKey,
                         BigDecimal quantity, BigDecimal factor,
                         Integer sortOrder) {
            this(parentNodeKey, childNodeKey, quantity, factor,
                    sortOrder, null, null, null, null);
        }

        public int sortOrderOrDefault() {
            return sortOrder == null ? 0 : sortOrder;
        }

        public String edgeTypeOrDefault() {
            return edgeType == null || edgeType.isBlank()
                    ? "" : edgeType.trim();
        }

        public BigDecimal unitFactorOrDefault() {
            return unitFactor == null ? BigDecimal.ONE : unitFactor;
        }

        public BigDecimal lossPercentOrDefault() {
            return lossPercent == null ? BigDecimal.ZERO : lossPercent;
        }

        /** Nhu cầu gộp cho một đơn vị node cha, theo đơn vị gốc con. */
        public BigDecimal effectiveQuantity() {
            BigDecimal q = quantity == null ? BigDecimal.ONE : quantity;
            BigDecimal f = factor == null ? BigDecimal.ONE : factor;
            BigDecimal loss = BigDecimal.ONE.add(
                    lossPercentOrDefault().movePointLeft(2));
            return q.multiply(f).multiply(unitFactorOrDefault())
                    .multiply(loss);
        }
    }

    /**
     * Version cấu trúc một cấp của một node cha. Published là bất
     * biến: sửa cấu trúc = tạo version mới. effectiveTo null = mở.
     */
    public record GraphVersion(String id, String graphKey,
                               String parentNodeKey, int versionNo,
                               VersionStatus status,
                               LocalDate effectiveFrom,
                               LocalDate effectiveTo,
                               List<GraphEdge> edges,
                               String contentHash, String createdBy,
                               Instant createdAt, Instant publishedAt) {
    }

    public record CreateVersion(String parentNodeKey,
                                LocalDate effectiveFrom,
                                LocalDate effectiveTo,
                                List<GraphEdge> edges) {
    }

    /** Một dòng explosion: đường đi đầy đủ + quantity tích lũy. */
    public record ExplosionLine(String nodeKey, String label,
                                String nodeType, int level,
                                List<String> path,
                                BigDecimal quantityPer,
                                BigDecimal cumulativeQuantity,
                                Integer versionNo, boolean leaf,
                                boolean masked, String edgeType,
                                String unit, BigDecimal lossPercent) {
    }

    public record ExplosionResult(String graphKey, String rootNodeKey,
                                  LocalDate asOf,
                                  BigDecimal rootQuantity,
                                  List<ExplosionLine> lines,
                                  Map<String, BigDecimal> totals,
                                  boolean truncated, int maxDepth,
                                  int maxNodes) {
    }

    /** Một đường where-used: node đích xuất hiện dưới các tổ tiên. */
    public record WhereUsedLine(String ancestorNodeKey, String label,
                                int level, List<String> path,
                                BigDecimal cumulativeQuantity,
                                Integer versionNo, boolean masked,
                                String edgeType, String unit,
                                BigDecimal lossPercent) {
    }

    public record WhereUsedResult(String graphKey, String nodeKey,
                                  LocalDate asOf,
                                  List<WhereUsedLine> lines,
                                  boolean truncated) {
    }

    /** Snapshot pin explosion tại thời điểm dùng, kèm hash nội dung. */
    public record GraphSnapshot(String id, String graphKey,
                                String rootNodeKey, LocalDate asOf,
                                BigDecimal rootQuantity,
                                String consumerRef,
                                ExplosionResult explosion,
                                String contentHash, String createdBy,
                                Instant createdAt) {
    }

    public record CreateSnapshot(String rootNodeKey, LocalDate asOf,
                                 BigDecimal quantity,
                                 String consumerRef) {
    }

    public record EdgeChange(String childNodeKey, String change,
                             BigDecimal beforeQuantity,
                             BigDecimal afterQuantity,
                             String edgeType, String unit) {
    }

    /**
     * Impact khi đổi version của một node cha: cạnh thêm/bớt/đổi
     * quantity và các tổ tiên bị ảnh hưởng (where-used của node cha).
     */
    public record ImpactResult(String graphKey, String parentNodeKey,
                               Integer fromVersionNo, int toVersionNo,
                               List<EdgeChange> changes,
                               List<String> affectedAncestors,
                               boolean truncated) {
    }

    /** Cây lồng cho picker element (treeSelect binding dataGraph). */
    public record PickerNode(String value, String title,
                             BigDecimal cumulativeQuantity,
                             Integer versionNo, boolean masked,
                             List<PickerNode> children) {
    }

    public record PickerResult(String graphKey, String relationType,
                               String rootNodeKey, LocalDate asOf,
                               PickerNode root, boolean truncated) {
    }
}
