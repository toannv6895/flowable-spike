package com.example.spike.datagraph.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.example.spike.datagraph.api.DataGraphModels.CreateGraph;
import com.example.spike.datagraph.api.DataGraphModels.CreateSnapshot;
import com.example.spike.datagraph.api.DataGraphModels.CreateVersion;
import com.example.spike.datagraph.api.DataGraphModels.ExplosionResult;
import com.example.spike.datagraph.api.DataGraphModels.GraphDef;
import com.example.spike.datagraph.api.DataGraphModels.GraphNode;
import com.example.spike.datagraph.api.DataGraphModels.GraphSnapshot;
import com.example.spike.datagraph.api.DataGraphModels.GraphVersion;
import com.example.spike.datagraph.api.DataGraphModels.ImpactResult;
import com.example.spike.datagraph.api.DataGraphModels.PickerResult;
import com.example.spike.datagraph.api.DataGraphModels.UpsertNode;
import com.example.spike.datagraph.api.DataGraphModels.WhereUsedResult;

/**
 * Hợp đồng graph dữ liệu generic. Mọi thao tác scoped theo tenant;
 * {@code canViewSensitive} quyết định mask node restricted
 * (fail-closed: false thì mask). Giới hạn độ sâu/số node luôn bị
 * ép phía server, tham số caller chỉ được thu hẹp.
 */
public interface DataGraphService {

    GraphDef createGraph(String tenantId, String actor,
                         CreateGraph command);

    List<GraphDef> listGraphs(String tenantId);

    GraphDef getGraph(String tenantId, String graphKey);

    GraphNode upsertNode(String tenantId, String actor, String graphKey,
                         UpsertNode command, boolean canViewSensitive);

    List<GraphNode> listNodes(String tenantId, String graphKey,
                              String query, int limit,
                              boolean canViewSensitive);

    GraphVersion createVersion(String tenantId, String actor,
                               String graphKey, CreateVersion command);

    List<GraphVersion> listVersions(String tenantId, String graphKey,
                                    String parentNodeKey);

    GraphVersion publishVersion(String tenantId, String actor,
                                String graphKey, String versionId);

    ExplosionResult explode(String tenantId, String graphKey,
                            String rootNodeKey, LocalDate asOf,
                            BigDecimal quantity, Integer maxDepth,
                            Integer maxNodes,
                            boolean canViewSensitive);

    WhereUsedResult whereUsed(String tenantId, String graphKey,
                              String nodeKey, LocalDate asOf,
                              Integer maxDepth, Integer maxNodes,
                              boolean canViewSensitive);

    PickerResult picker(String tenantId, String graphKey,
                        String rootNodeKey, LocalDate asOf,
                        Integer maxDepth, Integer maxNodes,
                        boolean canViewSensitive);

    GraphSnapshot createSnapshot(String tenantId, String actor,
                                 String graphKey,
                                 CreateSnapshot command,
                                 boolean canViewSensitive);

    GraphSnapshot getSnapshot(String tenantId, String graphKey,
                              String snapshotId);

    /** Snapshot theo consumerRef (ví dụ mã lệnh ở lớp ứng dụng). */
    List<GraphSnapshot> listSnapshots(String tenantId,
                                      String graphKey,
                                      String consumerRef);

    ImpactResult impact(String tenantId, String graphKey,
                        String versionId, boolean canViewSensitive);
}
