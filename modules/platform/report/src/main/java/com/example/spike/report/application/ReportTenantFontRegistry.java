package com.example.spike.report.application;

import java.awt.Font;
import java.awt.FontFormatException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.example.spike.report.domain.ReportFonts;

import net.sf.jasperreports.engine.fonts.FontFamily;
import net.sf.jasperreports.engine.fonts.SimpleFontFamily;

/**
 * Tenant-uploaded report fonts (MISSING lane D, 2026-12-29).
 * Bold/Active pattern: the tenant uploads a TTF/OTF, the
 * designer lists it in the font dropdown, and the server (not
 * browser CSS) supplies the font stream so PDF embeds it.
 *
 * <p>Fail-closed upload gate, in order: size cap, magic bytes
 * (TrueType 0x00010000 / 'true' / OpenType 'OTTO'; WOFF/WOFF2
 * and TrueType Collections are refused), AWT parse
 * ({@link Font#createFont} parses tables, it never executes
 * font code), then a glyph-coverage audit: the font must carry
 * the full Vietnamese set plus basic Latin, otherwise it is
 * refused at upload instead of printing tofu later. The
 * family name is read from the font itself, never trusted
 * from the client.
 *
 * <p>Definitions reference a font as
 * {@code tenant:<key>@v<version>} (pinned, tenant-scoped).
 * {@link #prepare} resolves every reference for the caller's
 * tenant, rewrites it to a registry-minted internal family
 * name, and returns the JasperReports font families to attach
 * to that render's context only — tenant fonts are never
 * registered globally, so one tenant's font cannot leak into
 * another tenant's render. Font bytes are written to a
 * content-addressed temp file for the JasperReports font
 * extension; the file is data, never executed.
 */
@Service
public class ReportTenantFontRegistry {

    public record TenantFont(String key, int version,
                             String tenantScope, String familyName,
                             String format, byte[] bytes,
                             String sha256, int glyphCount,
                             String createdBy) {
    }

    /** Persistence port; JDBC impl is postgres-profile only. */
    public interface Store {
        List<TenantFont> listMeta();

        Optional<TenantFont> find(String key, int version,
                                  String tenantScope);

        void insert(TenantFont font, Instant now);
    }

    /** Result of preparing a definition for one tenant render.
     *  The repository serves exactly the resolved fonts' bytes
     *  by content-addressed name; the file repository stays
     *  disabled in every render context. */
    public record Prepared(Map<String, Object> definition,
                           List<FontFamily> fontFamilies,
                           FontRepository repository) {
    }

    /** In-memory, exact-name-only font byte repository. */
    public static final class FontRepository implements
            net.sf.jasperreports.repo.StreamRepositoryService {
        private final Map<String, byte[]> fonts;

        FontRepository(Map<String, byte[]> fonts) {
            this.fonts = Map.copyOf(fonts);
        }

        @Override
        public java.io.InputStream getInputStream(String name) {
            byte[] bytes = fonts.get(name);
            return bytes == null ? null
                    : new ByteArrayInputStream(bytes);
        }

        @Override
        public java.io.OutputStream getOutputStream(String name) {
            return null;
        }

        @Override
        public net.sf.jasperreports.repo.Resource getResource(
                String name) {
            java.io.InputStream in = getInputStream(name);
            if (in == null) {
                return null;
            }
            var resource = new net.sf.jasperreports.repo
                    .InputStreamResource();
            resource.setInputStream(in);
            return resource;
        }

        @Override
        public void saveResource(String name,
                net.sf.jasperreports.repo.Resource resource) {
            throw new UnsupportedOperationException(
                    "tenant font repository is read-only");
        }

        @Override
        @SuppressWarnings("unchecked")
        public <K extends net.sf.jasperreports.repo.Resource>
                K getResource(String name, Class<K> type) {
            net.sf.jasperreports.repo.Resource resource =
                    getResource(name);
            return type.isInstance(resource)
                    ? (K) resource : null;
        }
    }

    public static final String GLOBAL = "GLOBAL";
    public static final int MAX_FONT_BYTES = 2 * 1024 * 1024;

    /** Vietnamese coverage set (S16 audit: 57 codepoints). */
    static final String VIETNAMESE =
            "àáâãèéêìíòóôõùúýăđơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ";
    static final String BASIC_LATIN =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    private static volatile ReportTenantFontRegistry instance;

    private final ObjectProvider<Store> stores;
    private final Store direct;
    private final Map<String, TenantFont> memory =
            new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public ReportTenantFontRegistry(ObjectProvider<Store> stores) {
        this.stores = stores;
        this.direct = null;
        instance = this;
    }

    /** Test/direct constructor. */
    public ReportTenantFontRegistry(Store direct) {
        this.stores = null;
        this.direct = direct;
        instance = this;
    }

    public ReportTenantFontRegistry() {
        this((Store) null);
    }

    public static ReportTenantFontRegistry current() {
        ReportTenantFontRegistry current = instance;
        if (current == null) {
            current = new ReportTenantFontRegistry();
        }
        return current;
    }

    private Store store() {
        if (direct != null) {
            return direct;
        }
        return stores == null ? null : stores.getIfAvailable();
    }

    private static String memKey(String key, int version,
                                 String scope) {
        return scope + "|" + key + "|" + version;
    }

    /** Fonts visible to a tenant (metadata only, no bytes). */
    public List<TenantFont> listForTenant(String tenant) {
        Map<String, TenantFont> visible = new LinkedHashMap<>();
        Store store = store();
        List<TenantFont> all = new ArrayList<>();
        if (store != null) {
            all.addAll(store.listMeta());
        }
        all.addAll(memory.values());
        for (TenantFont font : all) {
            if (GLOBAL.equals(font.tenantScope())
                    || (tenant != null
                            && tenant.equals(font.tenantScope()))) {
                visible.put(memKey(font.key(), font.version(),
                        font.tenantScope()), font);
            }
        }
        return List.copyOf(visible.values());
    }

    public Optional<TenantFont> resolve(String key, int version,
                                        String tenant) {
        if (tenant != null && !tenant.isBlank()) {
            Optional<TenantFont> own = find(key, version, tenant);
            if (own.isPresent()) {
                return own;
            }
        }
        return find(key, version, GLOBAL);
    }

    private Optional<TenantFont> find(String key, int version,
                                      String scope) {
        TenantFont cached = memory.get(memKey(key, version, scope));
        if (cached != null && cached.bytes() != null
                && cached.bytes().length > 0) {
            return Optional.of(cached);
        }
        Store store = store();
        return store == null ? Optional.empty()
                : store.find(key, version, scope);
    }

    /**
     * Validate and publish an uploaded font as the next version
     * for the tenant scope. Every gate fails closed with a
     * designer-readable reason; nothing is stored on refusal.
     */
    public synchronized TenantFont upload(String key,
            String tenantScope, byte[] bytes, String createdBy) {
        if (key == null || !key.matches("[a-z][a-z0-9-]{2,63}")) {
            throw new IllegalArgumentException(
                    "Khoá phông chữ không hợp lệ");
        }
        if (tenantScope == null || tenantScope.isBlank()) {
            throw new IllegalArgumentException(
                    "Phông chữ phải thuộc một đơn vị");
        }
        String format = validateFontBytes(bytes);
        Font parsed = parse(bytes);
        int glyphs = auditGlyphs(parsed);
        String family = parsed.getFamily();
        if (family == null || family.isBlank()
                || family.length() > 100) {
            throw new IllegalArgumentException(
                    "Không đọc được tên họ phông trong tệp");
        }
        int next = listForTenant(
                GLOBAL.equals(tenantScope) ? null : tenantScope)
                .stream()
                .filter(f -> f.key().equals(key)
                        && f.tenantScope().equals(tenantScope))
                .mapToInt(TenantFont::version).max().orElse(0) + 1;
        TenantFont font = new TenantFont(key, next, tenantScope,
                family, format, bytes.clone(), sha256(bytes),
                glyphs, createdBy);
        Store store = store();
        if (store != null) {
            store.insert(font, Instant.now());
        }
        memory.put(memKey(key, next, tenantScope), font);
        return font;
    }

    /** Magic + size gate. Returns "TTF" or "OTF". */
    static String validateFontBytes(byte[] bytes) {
        if (bytes == null || bytes.length < 12) {
            throw new IllegalArgumentException(
                    "Tệp phông chữ trống hoặc quá nhỏ");
        }
        if (bytes.length > MAX_FONT_BYTES) {
            throw new IllegalArgumentException(
                    "Tệp phông chữ vượt quá 2MB");
        }
        String magic = new String(bytes, 0, 4,
                StandardCharsets.ISO_8859_1);
        boolean ttf = (bytes[0] == 0 && bytes[1] == 1
                && bytes[2] == 0 && bytes[3] == 0)
                || "true".equals(magic) || "typ1".equals(magic);
        if (ttf) {
            return "TTF";
        }
        if ("OTTO".equals(magic)) {
            return "OTF";
        }
        // wOFF/wOF2 (web fonts), ttcf (collections) and anything
        // else (scripts, archives, renamed files) fail closed.
        throw new IllegalArgumentException(
                "Chỉ nhận phông TrueType (.ttf) hoặc OpenType (.otf)");
    }

    static Font parse(byte[] bytes) {
        try {
            return Font.createFont(Font.TRUETYPE_FONT,
                    new ByteArrayInputStream(bytes));
        } catch (FontFormatException | IOException e) {
            throw new IllegalArgumentException(
                    "Tệp phông chữ không đọc được hoặc bị hỏng");
        }
    }

    /** Full Vietnamese + basic Latin coverage or refusal. */
    static int auditGlyphs(Font font) {
        String required = BASIC_LATIN + VIETNAMESE
                + VIETNAMESE.toUpperCase(java.util.Locale.ROOT);
        int present = 0;
        StringBuilder missing = new StringBuilder();
        for (int i = 0; i < required.length(); i++) {
            char c = required.charAt(i);
            if (font.canDisplay(c)) {
                present++;
            } else if (missing.length() < 24) {
                missing.append(c);
            }
        }
        if (present < required.length()) {
            throw new IllegalArgumentException(
                    "Phông thiếu glyph tiếng Việt/Latin ("
                            + present + "/" + required.length()
                            + ", thiếu: " + missing
                            + "); hãy chọn phông đủ dấu tiếng Việt");
        }
        return present;
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256")
                            .digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Internal JasperReports family name for one pinned font.
     *  Tenant scope is hashed, never embedded in clear. */
    static String internalName(TenantFont font) {
        String scopeHash = sha256(font.tenantScope()
                .getBytes(StandardCharsets.UTF_8)).substring(0, 8);
        return ReportFonts.TENANT_INTERNAL_PREFIX + scopeHash
                + "-" + font.key() + "-v" + font.version();
    }

    /**
     * Resolve every {@code tenant:<key>@v<n>} font reference in
     * the definition (default font, styles, table styles) for
     * this tenant. Unresolvable or cross-tenant references
     * refuse the render. The returned families must be attached
     * to this render's JasperReportsContext only.
     */
    public Prepared prepare(Map<String, Object> definition,
                            String tenant) {
        if (definition == null) {
            return new Prepared(definition, List.of(), null);
        }
        Map<String, TenantFont> resolved = new LinkedHashMap<>();
        Map<String, Object> copy = rewrite(definition, tenant,
                resolved);
        if (resolved.isEmpty()) {
            return new Prepared(definition, List.of(), null);
        }
        Map<String, byte[]> bytesByLocation = new LinkedHashMap<>();
        for (TenantFont font : resolved.values()) {
            bytesByLocation.put(location(font), font.bytes());
        }
        FontRepository repository =
                new FontRepository(bytesByLocation);
        List<FontFamily> families = new ArrayList<>();
        for (TenantFont font : resolved.values()) {
            families.add(fontFamily(font, repository));
        }
        return new Prepared(copy, List.copyOf(families),
                repository);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> rewrite(Map<String, Object> node,
            String tenant, Map<String, TenantFont> resolved) {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : node.entrySet()) {
            Object value = entry.getValue();
            if ("fontFamily".equals(entry.getKey())
                    || "defaultFontFamily".equals(entry.getKey())) {
                copy.put(entry.getKey(),
                        rewriteFamily(value, tenant, resolved));
            } else if (value instanceof Map<?, ?> map) {
                copy.put(entry.getKey(), rewrite(
                        (Map<String, Object>) map, tenant, resolved));
            } else if (value instanceof List<?> list) {
                List<Object> items = new ArrayList<>();
                for (Object item : list) {
                    items.add(item instanceof Map<?, ?> map
                            ? rewrite((Map<String, Object>) map,
                                    tenant, resolved)
                            : item);
                }
                copy.put(entry.getKey(), items);
            } else {
                copy.put(entry.getKey(), value);
            }
        }
        return copy;
    }

    private Object rewriteFamily(Object value, String tenant,
            Map<String, TenantFont> resolved) {
        if (value instanceof String authored
                && ReportFonts.isTenantInternal(authored)) {
            // Only this registry mints internal names, on the
            // prepared copy. An authored TenantFont-* is a
            // forgery attempt (or a leaked internal name from
            // another tenant): refuse fail-closed with a clean
            // 400 instead of silently falling back through a
            // style (200) or failing the fill (500) through the
            // default font (QA đội D FAIL-3, 2026-12-29).
            throw new IllegalArgumentException(
                    "Tên phông nội bộ không được khai trực tiếp; "
                            + "hãy chọn phông đã tải lên của đơn vị");
        }
        if (value instanceof String authoredArial
                && "Arial".equals(authoredArial)) {
            // devH: a tenant-uploaded licensed Arial overrides
            // the bundled Arimo metric equivalent. Latest
            // version visible to this tenant (own scope first,
            // then GLOBAL); no upload keeps "Arial", which
            // lowers to Arimo at compile.
            Optional<TenantFont> uploaded =
                    latestUploadedArial(tenant);
            if (uploaded.isEmpty()) {
                return value;
            }
            TenantFont font = uploaded.get();
            if (font.bytes() == null
                    || font.bytes().length == 0) {
                throw new IllegalArgumentException(
                        "Phông chữ Arial đã tải lên thiếu dữ liệu phông");
            }
            if (!sha256(font.bytes()).equals(font.sha256())) {
                throw new IllegalArgumentException(
                        "Dữ liệu phông chữ Arial đã tải lên "
                                + "không khớp dấu vân tay đã đăng ký");
            }
            resolved.put(internalName(font), font);
            return internalName(font);
        }
        if (!(value instanceof String family)
                || !ReportFonts.isTenantRef(family)) {
            return value;
        }
        var matcher = ReportFonts.TENANT_REF.matcher(family);
        matcher.matches();
        String key = matcher.group(1);
        int version = Integer.parseInt(matcher.group(2));
        TenantFont font = resolve(key, version, tenant)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Phông chữ " + key + " phiên bản " + version
                                + " không tồn tại trong đơn vị này; "
                                + "hãy tải phông lên hoặc chọn phông khác"));
        if (font.bytes() == null || font.bytes().length == 0) {
            throw new IllegalArgumentException(
                    "Phông chữ " + key + " phiên bản " + version
                            + " thiếu dữ liệu phông");
        }
        // Re-audit on use: a stored row edited out-of-band must
        // not smuggle a different font past the upload gate.
        if (!sha256(font.bytes()).equals(font.sha256())) {
            throw new IllegalArgumentException(
                    "Dữ liệu phông chữ " + key
                            + " không khớp dấu vân tay đã đăng ký");
        }
        resolved.put(internalName(font), font);
        return internalName(font);
    }

    /** Latest tenant-uploaded font whose real family (read
     *  from the font file at upload) is Arial, own tenant
     *  scope before GLOBAL, with bytes loaded. */
    private Optional<TenantFont> latestUploadedArial(
            String tenant) {
        List<TenantFont> visible = listForTenant(tenant);
        for (String scope : new String[] {tenant, GLOBAL}) {
            if (scope == null || scope.isBlank()) {
                continue;
            }
            Optional<TenantFont> best = visible.stream()
                    .filter(f -> scope.equals(f.tenantScope())
                            && "Arial".equalsIgnoreCase(
                                    f.familyName()))
                    .max(java.util.Comparator.comparingInt(
                            TenantFont::version));
            if (best.isPresent()) {
                TenantFont meta = best.get();
                if (meta.bytes() != null
                        && meta.bytes().length > 0) {
                    return best;
                }
                Optional<TenantFont> full = find(meta.key(),
                        meta.version(), scope);
                if (full.isPresent()) {
                    return full;
                }
            }
        }
        return Optional.empty();
    }

    static String location(TenantFont font) {
        return "report-tenant-font-" + font.sha256() + "."
                + font.format().toLowerCase(java.util.Locale.ROOT);
    }

    /** JasperReports font family backed by the in-memory
     *  repository (data only; the extension parses, never runs,
     *  and no file path is ever resolved). */
    static SimpleFontFamily fontFamily(TenantFont font,
                                       FontRepository repository) {
        var context = new net.sf.jasperreports.engine
                .SimpleJasperReportsContext();
        context.setExtensions(
                net.sf.jasperreports.repo.RepositoryService.class,
                List.of(repository));
        SimpleFontFamily family = new SimpleFontFamily(context);
        family.setName(internalName(font));
        family.setNormal(location(font));
        family.setPdfEncoding("Identity-H");
        family.setPdfEmbedded(true);
        family.setDefaultExportFont(font.familyName());
        return family;
    }

}
