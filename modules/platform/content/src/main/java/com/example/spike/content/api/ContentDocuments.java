package com.example.spike.content.api;

/**
 * Hub document download/rendition/delete (step 6b B4 contract).
 * Consumer modules are allowlisted in ArchitectureRatchetTest
 * (content, hub, history). Error codes and payload shape are the
 * content services', unchanged; delete is the Hub delete with its
 * version-chain semantics.
 */
public interface ContentDocuments {

    DownloadedFile downloadForHub(String tenant, String id);

    RenditionFile thumbnailForHub(String tenant, String id);

    RenditionFile pdfForHub(String tenant, String id);

    void deleteForHub(String tenant, String id);

    boolean thumbnailConvertible(String mimeType);

    boolean pdfConvertible(String mimeType);

    record DownloadedFile(String name, String mimeType, long size,
                          byte[] bytes) {
    }

    record RenditionFile(String name, String mimeType, byte[] bytes) {
    }
}
