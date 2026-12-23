package com.example.spike.content.application;

import com.example.spike.content.api.ContentDocuments;
import org.springframework.stereotype.Component;

/** Adapter for the Hub document contract (step 6b B4). */
@Component
public class ContentDocumentsAdapter implements ContentDocuments {

    private final ContentService contentService;
    private final RenditionService renditionService;

    public ContentDocumentsAdapter(ContentService contentService,
                                   RenditionService renditionService) {
        this.contentService = contentService;
        this.renditionService = renditionService;
    }

    @Override
    public DownloadedFile downloadForHub(String tenant, String id) {
        ContentService.DownloadedFile file =
                contentService.downloadForHub(tenant, id);
        return new DownloadedFile(file.name(), file.mimeType(),
                file.size(), file.bytes());
    }

    @Override
    public RenditionFile thumbnailForHub(String tenant, String id) {
        RenditionService.RenditionFile file =
                renditionService.thumbnailForHub(tenant, id);
        return new RenditionFile(file.name(), file.mimeType(),
                file.bytes());
    }

    @Override
    public RenditionFile pdfForHub(String tenant, String id) {
        RenditionService.RenditionFile file =
                renditionService.pdfForHub(tenant, id);
        return new RenditionFile(file.name(), file.mimeType(),
                file.bytes());
    }

    @Override
    public void deleteForHub(String tenant, String id) {
        contentService.deleteForHub(tenant, id);
    }

    @Override
    public boolean thumbnailConvertible(String mimeType) {
        return RenditionService.thumbnailConvertible(mimeType);
    }

    @Override
    public boolean pdfConvertible(String mimeType) {
        return RenditionService.pdfConvertible(mimeType);
    }
}
