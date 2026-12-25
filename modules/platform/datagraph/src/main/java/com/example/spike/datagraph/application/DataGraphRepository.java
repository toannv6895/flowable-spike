package com.example.spike.datagraph.application;

import java.util.List;
import java.util.Optional;

import com.example.spike.datagraph.api.DataGraphModels.GraphDef;
import com.example.spike.datagraph.api.DataGraphModels.GraphNode;
import com.example.spike.datagraph.api.DataGraphModels.GraphSnapshot;
import com.example.spike.datagraph.api.DataGraphModels.GraphVersion;

/**
 * Port lưu trữ datagraph. Mọi truy vấn scoped tenant ở tầng này —
 * caller không bao giờ đọc chéo tenant qua port. Nạp toàn graph
 * (node + version + cạnh) cho một thao tác duyệt; cap ở service.
 */
public interface DataGraphRepository {

    void insertGraph(GraphDef def);

    Optional<GraphDef> findGraph(String tenantId, String graphKey);

    List<GraphDef> listGraphs(String tenantId);

    void upsertNode(String tenantId, GraphNode node);

    List<GraphNode> listNodes(String tenantId, String graphKey);

    void insertVersion(String tenantId, GraphVersion version);

    void updateVersionStatus(String tenantId, GraphVersion version);

    List<GraphVersion> listVersions(String tenantId, String graphKey);

    Optional<GraphVersion> findVersion(String tenantId, String graphKey,
                                       String versionId);

    void insertSnapshot(String tenantId, GraphSnapshot snapshot,
                        String payloadJson);

    Optional<StoredSnapshot> findSnapshot(String tenantId,
                                          String graphKey,
                                          String snapshotId);

    List<StoredSnapshot> listSnapshots(String tenantId,
                                       String graphKey,
                                       String consumerRef);

    record StoredSnapshot(GraphSnapshot snapshot, String payloadJson) {
    }
}
