package com.example.spike.content.application;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import javax.imageio.ImageIO;

import com.example.spike.content.api.ContentCaller;
import com.example.spike.content.api.ContentConstants;
import com.example.spike.content.api.ContentException;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import com.example.spike.content.infrastructure.persistence.ContentRenditionEntity;
import com.example.spike.content.infrastructure.persistence.ContentRenditionRepository;
import com.example.spike.content.infrastructure.storage.ContentFileStorage;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * DOC-08 rendition/preview: lazily generated, cached thumbnail + PDF
 * renditions.
 *
 * <p>Observed on the demo (documents research 2026-12-18, section 12.8):
 * the thumbnail endpoint generates on first call even when
 * {@code thumbnailRenditionAvailable} is false; the PDF rendition is 200
 * for a generated .docx and a clean 404 for a PDF original (the PDF
 * itself is the preview). The local paths
 * ({@code /api/platform-api/content-items/{id}/thumbnail|pdf}) are
 * own-decision, next to the observed {@code previewUrl}/{@code pdfUrl}
 * response fields.
 *
 * <p>Conversion is in-process and clean-room: ImageIO resize for
 * png/jpeg/gif, PDFBox first-page render for PDF, and the DOC-09
 * POI/PDFBox text-only pipeline for .docx/text PDF renditions (a
 * .docx/text thumbnail renders the first page of its PDF rendition,
 * matching the observed .docx thumbnail). Anything not convertible —
 * folder, URL attachment without bytes, unsupported type, corrupt
 * bytes — is a clean 404 {@code renditionNotAvailable}, never a 500,
 * and never blocks downloading the original.
 *
 * <p>Cache: one {@code content_rendition} row per item + kind, bytes in
 * the shared {@link ContentFileStorage}. Every version is its own content
 * item row, so a new version has no cache row and regenerates; deleting
 * an item (or its whole version chain / folder subtree) deletes the
 * rendition rows and bytes via {@link #deleteForItems}.
 *
 * <p>Permission and tenant isolation match download: another tenant's
 * item is 404, a caller without {@code document.view} is 403.
 */
@Service
public class RenditionService {

    public record RenditionFile(String name, String mimeType, byte[] bytes) {
    }

    private final ContentItemRepository itemRepository;
    private final ContentRenditionRepository renditionRepository;
    private final ContentPermissionService permissionService;
    private final DocumentRenderService documentRenderService;
    private final ContentFileStorage storage;

    public RenditionService(ContentItemRepository itemRepository,
                            ContentRenditionRepository renditionRepository,
                            ContentPermissionService permissionService,
                            DocumentRenderService documentRenderService,
                            ContentFileStorage storage) {
        this.itemRepository = itemRepository;
        this.renditionRepository = renditionRepository;
        this.permissionService = permissionService;
        this.documentRenderService = documentRenderService;
        this.storage = storage;
    }

    /** Whether a thumbnail can be generated for this mime type. */
    public static boolean thumbnailConvertible(String mimeType) {
        return ContentConstants.MIME_PNG.equals(mimeType)
                || ContentConstants.MIME_JPEG.equals(mimeType)
                || ContentConstants.MIME_GIF.equals(mimeType)
                || ContentConstants.MIME_PDF.equals(mimeType)
                || pdfConvertible(mimeType);
    }

    /** Whether a PDF rendition can be generated (never for a PDF). */
    public static boolean pdfConvertible(String mimeType) {
        return ContentConstants.MIME_DOCX.equals(mimeType)
                || ContentConstants.MIME_TEXT_PLAIN.equals(mimeType);
    }

    @Transactional
    public synchronized RenditionFile thumbnail(ContentCaller caller, String id) {
        return rendition(caller, id, ContentConstants.RENDITION_THUMBNAIL);
    }

    @Transactional
    public synchronized RenditionFile pdf(ContentCaller caller, String id) {
        return rendition(caller, id, ContentConstants.RENDITION_PDF);
    }

    /**
     * Hub DOC-11 admin preview: tenant-scoped, bypasses the Work
     * document permission (the Hub gate already ran).
     */
    @Transactional
    public synchronized RenditionFile thumbnailForHub(String tenant,
                                                      String id) {
        return renditionForTenant(tenant, id,
                ContentConstants.RENDITION_THUMBNAIL);
    }

    @Transactional
    public synchronized RenditionFile pdfForHub(String tenant, String id) {
        return renditionForTenant(tenant, id, ContentConstants.RENDITION_PDF);
    }

    /**
     * Delete rendition rows + bytes for deleted content items. Called by
     * ContentService.deleteRows so chain/folder/form-file deletes all
     * clean the cache; missing bytes delete cleanly.
     */
    @Transactional
    public void deleteForItems(Collection<ContentItemEntity> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        String tenant = rows.iterator().next().getTenantId();
        List<String> itemIds = rows.stream()
                .map(ContentItemEntity::getId).toList();
        List<ContentRenditionEntity> renditions = renditionRepository
                .findByTenantIdAndContentItemIdIn(tenant, itemIds);
        if (renditions.isEmpty()) {
            return;
        }
        renditionRepository.deleteAll(renditions);
        for (ContentRenditionEntity rendition : renditions) {
            try {
                storage.delete(rendition.getStorageName());
            } catch (IOException e) {
                throw new ContentException(ContentConstants.ERR_INVALID, 500,
                        ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE,
                        "Rendition cannot be deleted: " + e.getMessage());
            }
        }
    }

    // --- internals ---------------------------------------------------------

    private RenditionFile rendition(ContentCaller caller, String id, String kind) {
        String tenant = caller.effectiveTenant();
        ContentItemEntity item = itemRepository.findByIdAndTenantId(id, tenant)
                .orElseThrow(() -> ContentException.notFound(
                        "Content item " + id + " not found"));
        var ctx = permissionService.context(caller);
        if (!permissionService.can(ctx, item, ContentConstants.PERM_VIEW)) {
            throw ContentException.forbidden(
                    "Permission " + ContentConstants.PERM_VIEW + " is required");
        }
        return renditionForTenant(tenant, id, kind);
    }

    private RenditionFile renditionForTenant(String tenant, String id,
                                             String kind) {
        ContentItemEntity item = itemRepository.findByIdAndTenantId(id, tenant)
                .orElseThrow(() -> ContentException.notFound(
                        "Content item " + id + " not found"));
        boolean thumbnail = ContentConstants.RENDITION_THUMBNAIL.equals(kind);
        boolean convertible = !item.isFolder() && (thumbnail
                ? thumbnailConvertible(item.getMimeType())
                : pdfConvertible(item.getMimeType()));
        if (!convertible) {
            throw notAvailable(item, kind);
        }
        ContentRenditionEntity cached = renditionRepository
                .findByTenantIdAndContentItemIdAndKind(tenant, item.getId(), kind)
                .orElse(null);
        if (cached != null) {
            byte[] bytes = readStored(cached.getStorageName());
            if (bytes != null) {
                // Cache hit: no regeneration, row untouched.
                return new RenditionFile(fileName(item, kind),
                        cached.getMimeType(), bytes);
            }
            // Orphaned cache row (bytes gone): regenerate into it below.
        }
        byte[] generated = generate(item, kind);
        String mimeType = thumbnail
                ? ContentConstants.MIME_PNG : ContentConstants.MIME_PDF;
        String storageName = storageName(item, kind);
        storeBytes(storageName, generated, mimeType);
        ContentRenditionEntity row = cached == null
                ? new ContentRenditionEntity() : cached;
        if (cached == null) {
            row.setId(UUID.randomUUID().toString());
            row.setTenantId(tenant);
            row.setContentItemId(item.getId());
            row.setKind(kind);
        }
        row.setStorageName(storageName);
        row.setMimeType(mimeType);
        row.setSize(generated.length);
        row.setCreatedAt(Instant.now());
        renditionRepository.save(row);
        return new RenditionFile(fileName(item, kind), mimeType, generated);
    }

    private byte[] generate(ContentItemEntity item, String kind) {
        byte[] source = readSourceBytes(item);
        try {
            if (ContentConstants.RENDITION_PDF.equals(kind)) {
                return pdfRendition(item, source);
            }
            return thumbnailPng(item, source);
        } catch (ContentException e) {
            // Corrupt/unreadable source (e.g. magic bytes only) is a
            // clean 404, matching the observed PDF-rendition 404.
            throw notAvailable(item, kind);
        }
    }

    private byte[] pdfRendition(ContentItemEntity item, byte[] source) {
        if (ContentConstants.MIME_DOCX.equals(item.getMimeType())) {
            return documentRenderService.docxToPdf(source);
        }
        String text = new String(source, StandardCharsets.UTF_8);
        return documentRenderService.textToPdf(
                List.of(text.split("\r\n|\r|\n", -1)));
    }

    private byte[] thumbnailPng(ContentItemEntity item, byte[] source) {
        BufferedImage image;
        String mimeType = item.getMimeType();
        if (ContentConstants.MIME_PDF.equals(mimeType)) {
            image = pdfFirstPage(source);
        } else if (pdfConvertible(mimeType)) {
            // .docx/text thumbnail = first page of the PDF rendition
            // (observed: thumbnail 200 for the generated .docx).
            image = pdfFirstPage(pdfRendition(item, source));
        } else {
            image = readImage(item, source);
        }
        return encodePng(scaleDown(item, image));
    }

    private BufferedImage readImage(ContentItemEntity item, byte[] source) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(source));
            if (image == null) {
                throw notAvailable(item, ContentConstants.RENDITION_THUMBNAIL);
            }
            return image;
        } catch (IOException | RuntimeException e) {
            throw notAvailable(item, ContentConstants.RENDITION_THUMBNAIL);
        }
    }

    private BufferedImage pdfFirstPage(byte[] pdfBytes) {
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            if (document.getNumberOfPages() == 0) {
                throw new IOException("PDF has no pages");
            }
            var page = document.getPage(0);
            float width = page.getCropBox().getWidth();
            float height = page.getCropBox().getHeight();
            float scale = Math.min(1f, ContentConstants.THUMBNAIL_MAX_DIMENSION
                    / Math.max(width, height));
            BufferedImage image = new PDFRenderer(document)
                    .renderImage(0, Math.max(scale, 0.01f));
            if (image == null) {
                throw new IOException("PDF page did not render");
            }
            return image;
        } catch (IOException | RuntimeException e) {
            throw new ContentException(ContentConstants.ERR_NOT_FOUND, 404,
                    ContentConstants.PROBLEM_RENDITION_NOT_AVAILABLE,
                    "PDF page cannot be rendered");
        }
    }

    /** Resize so the longest edge fits the cap; never upscale. */
    private BufferedImage scaleDown(ContentItemEntity item, BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int longest = Math.max(width, height);
        if (width <= 0 || height <= 0) {
            throw notAvailable(item, ContentConstants.RENDITION_THUMBNAIL);
        }
        if (longest <= ContentConstants.THUMBNAIL_MAX_DIMENSION) {
            return image;
        }
        double factor = (double) ContentConstants.THUMBNAIL_MAX_DIMENSION / longest;
        int targetWidth = Math.max(1, (int) Math.round(width * factor));
        int targetHeight = Math.max(1, (int) Math.round(height * factor));
        BufferedImage scaled = new BufferedImage(targetWidth, targetHeight,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = scaled.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING,
                    RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(image, 0, 0, targetWidth, targetHeight, null);
        } finally {
            graphics.dispose();
        }
        return scaled;
    }

    private byte[] encodePng(BufferedImage image) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (!ImageIO.write(image, "png", out)) {
                throw new IOException("No PNG writer available");
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new ContentException(ContentConstants.ERR_NOT_FOUND, 404,
                    ContentConstants.PROBLEM_RENDITION_NOT_AVAILABLE,
                    "Thumbnail cannot be encoded");
        }
    }

    private byte[] readSourceBytes(ContentItemEntity item) {
        byte[] bytes = item.getStorageName() == null
                ? null : readStored(item.getStorageName());
        if (bytes == null || bytes.length == 0) {
            throw notAvailable(item, ContentConstants.RENDITION_THUMBNAIL);
        }
        return bytes;
    }

    private byte[] readStored(String storageName) {
        try {
            InputStream in = storage.open(storageName).orElse(null);
            if (in == null) {
                return null;
            }
            try (in) {
                return in.readAllBytes();
            }
        } catch (IOException e) {
            return null;
        }
    }

    private void storeBytes(String storageName, byte[] bytes, String mimeType) {
        try {
            // Filesystem put does not replace; clear any orphan first.
            storage.delete(storageName);
            storage.put(storageName, new ByteArrayInputStream(bytes),
                    bytes.length, mimeType);
        } catch (IOException e) {
            throw new ContentException(ContentConstants.ERR_INVALID, 500,
                    ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE,
                    "Rendition cannot be stored: " + e.getMessage());
        }
    }

    private String storageName(ContentItemEntity item, String kind) {
        String extension = ContentConstants.RENDITION_THUMBNAIL.equals(kind)
                ? "png" : "pdf";
        return item.getId() + "-rendition-" + kind + "." + extension;
    }

    private String fileName(ContentItemEntity item, String kind) {
        String name = item.getName() == null ? "content" : item.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return ContentConstants.RENDITION_THUMBNAIL.equals(kind)
                ? base + "-thumbnail.png" : base + ".pdf";
    }

    private ContentException notAvailable(ContentItemEntity item, String kind) {
        return new ContentException(ContentConstants.ERR_NOT_FOUND, 404,
                ContentConstants.PROBLEM_RENDITION_NOT_AVAILABLE,
                "No " + kind + " rendition available for content item "
                        + item.getId());
    }
}
