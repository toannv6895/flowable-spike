package com.example.spike.security.http;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.example.spike.web.api.HeaderIdentity;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.security.application.RbacSurface;
import com.example.spike.security.application.RbacSurfaceGate;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Nối cổng RBAC vào mọi direct API của Hub/Design/Work/Inspect
 * (lát 2, đóng carry-over F-01 + QA D-01/D-05): interceptor chạy
 * trước controller ở cả container thật lẫn MockMvc. Enforce bật
 * thì quyết định RBAC là hiệu lực — deny chặn 403 kể cả group
 * legacy đủ, allow mở bề mặt kể cả group legacy thiếu bằng cách
 * bổ sung group legacy tương đương vào request attribute để
 * cổng module sở hữu (Hub/Design/Work/Inspect/management) nhận
 * diện; shadow differential ghi mọi yêu cầu qua cổng. Thiếu
 * user là 403 fail-closed (Work giữ 401 của controller).
 *
 * <p>{@code /api/rbac/**} giữ cổng quản trị vai trò riêng;
 * {@code /api/design/governance/**} giữ enforce app-role riêng
 * của governance, không xét lại tại đây.
 */
@Component
public class RbacEnforceInterceptor implements HandlerInterceptor {

    static final String ERR_FORBIDDEN = "RBAC_FORBIDDEN";
    static final String FORBIDDEN_MESSAGE =
            "You do not have permission for this action";

    private record Route(RbacSurface surface, String permission,
                         boolean legacyAllowed,
                         String augmentedGroup,
                         List<String> alternativePermissions) {
        Route(RbacSurface surface, String permission,
              boolean legacyAllowed, String augmentedGroup) {
            this(surface, permission, legacyAllowed,
                    augmentedGroup, List.of());
        }
    }

    private final RbacSurfaceGate gate;
    private AuditTrail auditTrail;
    private List<String> extraOwnGatePrefixes = List.of();

    /**
     * Q1: operator-declared extra own-gate prefixes (extensions /
     * test fixtures with their own gate). Default empty: unknown
     * prefixes stay denied. Each entry must be an explicit
     * /api/... prefix; declaring one is a deliberate decision that
     * the owning module enforces its own gate.
     */
    @org.springframework.beans.factory.annotation.Value(
            "${spike.rbac.own-gate-prefixes:}")
    void setExtraOwnGatePrefixes(String configured) {
        if (configured == null || configured.isBlank()) {
            this.extraOwnGatePrefixes = List.of();
            return;
        }
        this.extraOwnGatePrefixes = Arrays.stream(
                configured.split(",")).map(String::trim)
                .filter(p -> p.startsWith("/api/")
                        || p.equals("/scim/v2")
                        || p.startsWith("/scim/v2/"))
                .map(RbacEnforceInterceptor::normalizePath)
                // Q1-fix (QA2 minor): "/api/" normalises to "/api",
                // which would own-gate every unknown /api/** and
                // silently disable the fail-closed registry. A
                // prefix must name at least one segment under /api.
                .filter(p -> {
                    boolean ok = !p.equals("/api");
                    if (!ok) {
                        System.getLogger(
                                RbacEnforceInterceptor.class.getName())
                                .log(System.Logger.Level.ERROR,
                                        "spike.rbac.own-gate-prefixes"
                                                + " entry normalises to"
                                                + " /api and is rejected"
                                                + " (too broad)");
                    }
                    return ok;
                })
                .toList();
    }

    /** Audit deny vào audit chính, tuỳ chọn ở unit test. */
    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setAuditTrail(AuditTrail auditTrail) {
        this.auditTrail = auditTrail;
    }

    public RbacEnforceInterceptor(RbacSurfaceGate gate) {
        this.gate = gate;
    }

    @Override
    public boolean preHandle(HttpServletRequest request,
                             HttpServletResponse response,
                             Object handler) throws Exception {
        String path = normalizePath(request.getRequestURI());
        String method = request.getMethod();
        String user = request.getHeader("X-User");
        Set<String> groups = parseGroups(
                request.getHeader("X-Groups"));
        Route route = route(path, method, user, groups);
        if (route == null) {
            // Q1 fail-closed registry: a prefix either routes above,
            // is explicitly own-gate/public below, or is denied.
            // Unknown /api/** must never fall through to a controller
            // (or a future controller) ungated.
            if (isOwnGatePath(path, method)
                    || !(path.equals("/api")
                            || path.startsWith("/api/"))) {
                return true;
            }
            auditUnknownPrefix(request, user, path, method);
            // 404, not 403: unknown prefix must not become an
            // existence oracle, and the clean-404 contract for
            // unknown API routes is preserved. Still fail-closed:
            // the request never reaches a controller.
            writeNotFound(response);
            return false;
        }
        var result = gate.check(route.surface(), route.permission(),
                route.legacyAllowed(),
                request.getHeader("X-Tenant"), user, groups);
        if (!result.enforceEnabled()) {
            return true;
        }
        // OR-permission (report-templates: report:report:update
        // hoac design:model:update): chi kiem quyen thay the khi
        // quyen chinh bi chan; mot quyen allow la du.
        // Deny tuong minh tren quyen chinh khong bi bypass
        // bang quyen thay the (assurance).
        if (!result.effectiveAllowed() && !result.denyGrant()) {
            for (String alternative
                    : route.alternativePermissions()) {
                var alt = gate.check(route.surface(), alternative,
                        route.legacyAllowed(),
                        request.getHeader("X-Tenant"), user, groups);
                if (alt.effectiveAllowed()) {
                    result = alt;
                    break;
                }
            }
        }
        if (result.effectiveAllowed()) {
            boolean fineHub = route.surface() == RbacSurface.HUB
                    && groups.stream().anyMatch(g -> g != null
                            && g.startsWith("hub:"));
            if (route.augmentedGroup() != null && !fineHub
                    && !groups.contains(route.augmentedGroup())) {
                request.setAttribute(
                        HeaderIdentity.RBAC_AUGMENTED_GROUPS_ATTRIBUTE,
                        Set.of(route.augmentedGroup()));
            }
            return true;
        }
        // Work thiếu user giữ contract 401 của controller.
        if (route.surface() == RbacSurface.WORK
                && (user == null || user.isBlank())) {
            return true;
        }
        auditDeny(request, route, user, path, method);
        writeForbidden(response, path);
        return false;
    }

    private static void writeForbidden(HttpServletResponse response,
                                       String path) throws Exception {
        byte[] body = ("{\"errorCode\":\"" + errorCodeFor(path)
                + "\",\"message\":\"" + FORBIDDEN_MESSAGE + "\"}")
                .getBytes(StandardCharsets.UTF_8);
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
        response.flushBuffer();
    }

    private static void writeNotFound(HttpServletResponse response)
            throws Exception {
        byte[] body = ("{\"errorCode\":\"NOT_FOUND\","
                + "\"message\":\"The requested resource was "
                + "not found\"}").getBytes(StandardCharsets.UTF_8);
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
        response.flushBuffer();
    }

    private void auditUnknownPrefix(HttpServletRequest request,
                                    String user, String path,
                                    String method) {
        if (auditTrail == null) {
            return;
        }
        try {
            auditTrail.record(AuditTrail.AuditEvent.user(
                    request.getHeader("X-Tenant"),
                    AuditDefaults.AUTHORITY, "rbac.deny", user,
                    "permission", "unknown-prefix",
                    AuditDefaults.DENIED,
                    method + " " + sanitizedPath(path)
                            + " outcome=denied-unknown-prefix")
                    .withContext(AuditTrail.Context.of("security",
                            "rbac").withSensitive(true)));
        } catch (RuntimeException ignored) {
            // Audit does not change the deny decision.
        }
    }

    /**
     * Q1 explicit own-gate / public allowlist: these prefixes are
     * NOT ungated; each owning module enforces its own gate
     * (verified Q1-2, file references in the Q1 ledger). Anything
     * not routed and not listed here is denied above.
     */
    boolean isOwnGatePath(String path, String method) {
        for (String prefix : extraOwnGatePrefixes) {
            if (under(path, prefix)) {
                return true;
            }
        }
        if (path == null) {
            return false;
        }
        // Role-admin API: RbacController/PersonaController
        // requireAdmin/requireReader (admin or identity:role:admin).
        if (under(path, "/api/rbac")) {
            return true;
        }
        // Governance app-role enforce lives in the governance module.
        if (under(path, "/api/design/governance")) {
            return true;
        }
        // Identity login/me/config/discovery/SAML + admin/access
        // subtrees routed above; session/BFF filters + controller
        // gates own the rest.
        if (under(path, "/api/identity")) {
            return true;
        }
        // Inbox (identified user) + approval-links (token credential)
        // + emails routed above.
        if (under(path, "/api/notifications")) {
            return true;
        }
        // Page data ACL by object (Workspace App grant), see route().
        if ("GET".equals(method)
                && path.matches("/api/pages/[^/]+/data(/export\\.csv)?")) {
            return true;
        }
        // Module RBAC/ACL gates (decide() with module permissions,
        // fail-closed, tenant-scoped): allocation, assignment,
        // business-api (AuthoringGate), comments (object ACL),
        // data-sources, ledger, record-approvals, schedules,
        // table-preferences (identified user only).
        for (String prefix : List.of("/api/allocation",
                "/api/assignment", "/api/business-api",
                "/api/comments", "/api/data-sources", "/api/ledger",
                "/api/record-approvals", "/api/schedules",
                "/api/table-preferences")) {
            if (under(path, prefix)) {
                return true;
            }
        }
        // Channel webhook: per-channel token credential gate in
        // the event-registry module (route() returns null there).
        if (under(path, "/api/event-registry")
                && path.contains("/webhooks/")) {
            return true;
        }
        // SCIM provisioner bearer gate in ScimService.
        return under(path, "/scim/v2");
    }

    /**
     * Canonicalise before routing so prefix variants cannot slip
     * past the registry: percent-decode, collapse duplicate
     * slashes, strip matrix params, drop trailing slash, lowercase
     * (Spring paths are case-sensitive, so a case variant would
     * 404 at the controller; routing it here can only deny more).
     */
    static String normalizePath(String raw) {
        if (raw == null || raw.isBlank()) {
            return "/";
        }
        String path = raw;
        try {
            path = java.net.URLDecoder.decode(path.replace("+", "%2B"),
                    StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ignored) {
            // Malformed encoding: keep raw, registry will deny it.
        }
        path = path.replaceAll("/{2,}", "/");
        StringBuilder out = new StringBuilder();
        for (String segment : path.split("/")) {
            int semi = segment.indexOf(';');
            if (semi >= 0) {
                segment = segment.substring(0, semi);
            }
            if (segment.equals("..")) {
                int cut = out.lastIndexOf("/");
                if (cut >= 0) {
                    out.setLength(cut);
                }
            } else if (!segment.isEmpty() && !segment.equals(".")) {
                out.append('/').append(segment);
            }
        }
        String normalized = out.length() == 0 ? "/" : out.toString();
        return normalized.toLowerCase(java.util.Locale.ROOT);
    }

    private void auditDeny(HttpServletRequest request, Route route,
                           String user, String path, String method) {
        if (auditTrail == null) {
            return;
        }
        try {
            // R3: package deploy/rollback bi chan o cong RBAC van
            // audit dung action/category cua controller gate.
            java.util.regex.Matcher pkg = java.util.regex.Pattern
                    .compile("^/api/design/apps/([^/]+)/package/"
                            + "(deploy|rollback)$")
                    .matcher(path == null ? "" : path);
            if (pkg.matches()) {
                auditTrail.record(AuditTrail.AuditEvent.user(
                        request.getHeader("X-Tenant"),
                        AuditDefaults.CONFIG,
                        "app-package." + pkg.group(2), user,
                        "appPackage", pkg.group(1),
                        AuditDefaults.FAILURE,
                        "rejected: rbac gate permission="
                                + route.permission())
                        .withContext(AuditTrail.Context.of(
                                "security", "design")
                                .withSensitive(true)));
                return;
            }
            auditTrail.record(AuditTrail.AuditEvent.user(
                    request.getHeader("X-Tenant"),
                    AuditDefaults.AUTHORITY, "rbac.deny", user,
                    "permission", route.permission(),
                    AuditDefaults.DENIED,
                    method + " " + sanitizedPath(path)
                            + " surface=" + route.surface()
                            + " permission=" + route.permission()
                            + " outcome=denied")
                    .withContext(AuditTrail.Context.of("security",
                            route.surface().name().toLowerCase())
                            .withSensitive(true)));
        } catch (RuntimeException ignored) {
            // Audit không phá quyết định deny.
        }
    }

    /**
     * Ánh xạ tập trung đường API → bề mặt + permission + gate cũ
     * + group bổ sung (lát ẩn-theo-quyền 2026-12-24). Ngoài các
     * tiền tố bề mặt Hub/Design/Work/Inspect/SLA, mọi API lộ
     * count/search/facet/export/deep-link/admin/secret/audit
     * đều qua cổng này trước controller: không quyền xem là 403
     * tại đây (không lộ count/search), readonly chỉ có permission
     * đọc nên ghi/xuất bị chặn, POST truy vấn thuần
     * (search/query/aggregate/audit-trail) tính là đọc.
     * Đối tượng nhạy cảm không được xem trả 404 ở tầng sở hữu
     * (ví dụ Workspace App deep-link), không phải ở đây.
     *
     * <p>Giữ cổng riêng, không xét tại đây:
     * {@code /api/rbac/**} (quản trị vai trò),
     * {@code /api/design/governance/**} (app-role),
     * {@code /api/identity} đăng nhập/me/config,
     * webhook kênh + approval-link theo token (token là
     * credential), và API ACL theo đối tượng
     * (comments/table-preferences/business-api).
     */
    static Route route(String path, String method, String user,
                       Set<String> groups) {
        if (path == null) {
            return null;
        }
        boolean write = isWrite(path, method);
        if (under(path, "/api/hub")) {
            return surface(RbacSurface.HUB, path, method, user,
                    groups, "access-hub");
        }
        if (under(path, "/api/audit")) {
            boolean legacy = groups.contains("admin")
                    || groups.contains("access-hub")
                    || groups.contains("access-hub-readonly")
                    || groups.contains("access-identity-admin");
            // Ghi quản trị audit (retention PUT/purge, legal
            // hold, erasure) là permission ghi riêng: readonly
            // xem được trail nhưng không ghi được; danh sách
            // hold/erasure cũng cần quyền ghi vì lộ subject.
            // Trước FIX-QA mọi method đều map sang audit:read +
            // augment access-hub nên readonly đặt được legal
            // hold và purge được retention.
            if (write || path.contains("/legal-holds")
                    || path.contains("/erasures")) {
                return new Route(RbacSurface.HUB,
                        "hub:permission:audit:write",
                        groups.contains("admin")
                                || groups.contains("access-hub")
                                || groups.contains(
                                        "access-identity-admin"),
                        "access-hub");
            }
            // Xuất audit là permission riêng: readonly xem được
            // nhưng không xuất được.
            if (path.endsWith("/export")) {
                return new Route(RbacSurface.HUB,
                        "audit:log:export",
                        groups.contains("admin")
                                || groups.contains("access-hub")
                                || groups.contains(
                                        "access-identity-admin"),
                        "access-hub");
            }
            return new Route(RbacSurface.HUB,
                    "hub:permission:audit:read", legacy,
                    "access-hub");
        }
        if (under(path, "/api/design/governance")) {
            return null;
        }
        if (under(path, "/api/report-templates")) {
            // Report designer render tren prefix rieng: KHONG dung
            // /api/reports (search-reports count/facet, work:task:view)
            // va khong nam duoi /api/design. Preview du lieu that =
            // view; preview nhap rows mau + validate = update (hoac
            // design:model:update); print/export = export (du lieu
            // roi he thong). Quyen design:report:* cu van duoc chap
            // nhan qua alternative de khong vo role da gan.
            boolean designRead = RbacSurfaceGate.legacyAllowed(
                    RbacSurface.DESIGN, false, user, groups);
            boolean designWrite = RbacSurfaceGate.legacyAllowed(
                    RbacSurface.DESIGN, true, user, groups);
            if (path.contains("/definitions/")) {
                // Draft/publish/versions/ACL la be mat thiet ke:
                // update cho ca doc versions/ACL; thay ACL con
                // bi service khoa admin-only o lop trong.
                return new Route(RbacSurface.DESIGN,
                        "report:report:update", designWrite,
                        "access-modeling-write",
                        List.of("design:model:update"));
            }
            if (path.endsWith("/jrxml/export")) {
                // QASEC-01: JRXML embeds the canonical definition
                // + dataset schema, so it leaves the system like
                // every export format: report:report:export route
                // (dataset EXPORT + ACL + tenant in the service),
                // never the modeling-write designer route.
                return new Route(RbacSurface.DESIGN,
                        "report:report:export", designWrite,
                        "access-modeling-write",
                        List.of("design:report:export"));
            }
            if (path.endsWith("/preview/sample")
                    || path.endsWith("/validate")
                        || path.contains("/validate/")
                    || path.contains("/jrxml/")
                    || path.contains("/spi/")
                    || path.contains("/shared-styles")
                    || path.contains("/tenant-fonts")
                    || path.contains("/source/")) {
                // JRXML import la tep thiet ke vao he thong: quyen
                // designer update; import con khoa admin o
                // controller.
                return new Route(RbacSurface.DESIGN,
                        "report:report:update", designWrite,
                        "access-modeling-write",
                        List.of("design:model:update"));
            }
            if (path.endsWith("/export")
                    || path.endsWith("/print")) {
                return new Route(RbacSurface.DESIGN,
                        "report:report:export", designWrite,
                        "access-modeling-write",
                        List.of("design:report:export"));
            }
            if (path.endsWith("/pageless/rows")) {
                // Pageless rows: xem du lieu that theo READ
                // (own-decision 2026-12-28, QA28-F-3); dataset
                // READ theo grant van bat buoc o resolver, tai
                // file/print/preview PDF van export o tren.
                return new Route(RbacSurface.DESIGN,
                        "report:report:view", designRead,
                        "access-design",
                        List.of("design:report:view",
                                "design:model:view"));
            }
            // preview (du lieu that), datasets catalog va duong
            // con lai duoi prefix: view, fail-closed.
            return new Route(RbacSurface.DESIGN,
                    "report:report:view", designRead,
                    "access-design",
                    List.of("design:report:view",
                            "design:model:view"));
        }
        if (under(path, "/api/data-graphs")) {
            // Graph du lieu generic (ADR-0013): doc theo view, ghi
            // theo create/update, publish la permission rieng
            // (nhay cam). Gate legacy Design giu nguyen hieu luc;
            // RBAC allow thi bo sung group de gate module nhan dien.
            boolean designRead = RbacSurfaceGate.legacyAllowed(
                    RbacSurface.DESIGN, false, user, groups);
            boolean designWrite = RbacSurfaceGate.legacyAllowed(
                    RbacSurface.DESIGN, true, user, groups);
            if (path.endsWith("/publish")) {
                return new Route(RbacSurface.DESIGN,
                        "datagraph:graph:publish", designWrite,
                        "access-modeling-write");
            }
            if (!write) {
                return new Route(RbacSurface.DESIGN,
                        "datagraph:graph:view", designRead,
                        "access-design",
                        List.of("design:model:view"));
            }
            boolean create = "/api/data-graphs".equals(path)
                    || path.endsWith("/snapshots");
            return new Route(RbacSurface.DESIGN,
                    create ? "datagraph:graph:create"
                            : "datagraph:graph:update",
                    designWrite, "access-modeling-write",
                    List.of("design:model:update"));
        }
        if (under(path, "/api/design")
                || under(path, "/api/modeling")) {
            return surface(RbacSurface.DESIGN, path, method, user,
                    groups, write ? "access-modeling-write"
                            : "access-design");
        }
        if (under(path, "/api/service-registry")
                || under(path, "/api/data-objects")
                || under(path, "/api/data-dictionary")
                || under(path, "/api/master-data")) {
            // Owning-module quản trị (F-01): đọc theo view, ghi
            // theo update — reader Design không ghi được nữa dù
            // gate cũ của module cho access-design cả đọc/ghi.
            return new Route(RbacSurface.DESIGN,
                    !write ? "design:owning:view"
                            : "DELETE".equals(method)
                                    ? "design:owning:delete"
                                    : "design:owning:update",
                    write ? RbacSurfaceGate.legacyAllowed(
                            RbacSurface.DESIGN, true, user, groups)
                            : RbacSurfaceGate
                                    .legacyOwningAllowed(groups),
                    write ? "access-modeling-write"
                            : "access-design",
                    List.of(write ? "design:model:update"
                            : "design:model:view"));
        }
        // Dữ liệu Trang mẫu (GET data/export) là ACL theo đối tượng
        // như comments: cổng module page tự kiểm access-forms HOẶC
        // quyền xem qua Workspace App (fail-closed, gồm JSON hỏng).
        // Không xét cổng bề mặt tại đây — nếu không, viewer
        // Workspace App không đọc được dữ liệu của chính trang mình
        // được gắn quyền. Định nghĩa Design /api/pages/{key} và mọi
        // ghi vẫn qua cổng Work như cũ.
        if ("GET".equals(method)
                && path.matches("/api/pages/[^/]+/data(/export\\.csv)?")) {
            return null;
        }
        // Robert L09/L41: Form/Page definition deploy/update/
        // delete/validate is Design work, not Work. Runtime
        // submit/query/data stays on the Work surface below.
        Route definition = definitionRoute(path, method, groups);
        if (definition != null) {
            return definition;
        }
        Route extra = extraRoute(path, method, write, user, groups);
        if (extra != null) {
            return extra;
        }
        if (under(path, "/api/work") || under(path, "/api/forms")
                || under(path, "/api/pages")) {
            return surface(RbacSurface.WORK, path, method, user,
                    groups, "access-forms");
        }
        if (under(path, "/api/sla")) {
            // SLA là bề mặt riêng theo permission sla:sla:*;
            // group legacy access-slas/admin giữ nguyên hiệu lực,
            // RBAC allow thì bổ sung group để cổng module SLA
            // (SlaAccessControl) nhận diện.
            boolean legacy = groups.contains("admin")
                    || groups.contains("access-slas");
            String permission = "DELETE".equals(method)
                    ? "sla:sla:delete"
                    : write ? "sla:sla:update" : "sla:sla:view";
            return new Route(RbacSurface.WORK, permission, legacy,
                    "access-slas");
        }
        if (under(path, "/api/inspect")) {
            // Designer read-only on recordings + test-model export
            // (parity persona matrix): modeler (design publish)
            // reads, writes stay Inspect-only.
            boolean designerRead = "GET".equals(method)
                    && (path.equals("/api/inspect/recordings")
                            || path.matches("/api/inspect/recordings/[^/]+")
                            || path.matches(
                                    "/api/inspect/test-models/[^/]+/export"));
            if (designerRead) {
                return new Route(RbacSurface.INSPECT,
                        "inspect:instance:view",
                        RbacSurfaceGate.legacyAllowed(
                                RbacSurface.INSPECT, false, user,
                                groups),
                        "access-inspect",
                        List.of("design:model:publish"));
            }
            return surface(RbacSurface.INSPECT, path, method, user,
                    groups, "access-inspect");
        }
        return null;
    }


    /** Definition-management verbs under /api/forms|pages. */
    private static Route definitionRoute(String path, String method,
                                         Set<String> groups) {
        boolean forms = under(path, "/api/forms");
        boolean pages = under(path, "/api/pages");
        if (!forms && !pages) {
            return null;
        }
        String base = forms ? "/api/forms" : "/api/pages";
        String rest = path.substring(base.length());
        boolean designWrite = RbacSurfaceGate.legacyAllowed(
                RbacSurface.DESIGN, true, null, groups);
        if (rest.isEmpty() && "POST".equals(method)) {
            return new Route(RbacSurface.DESIGN,
                    "design:model:publish", designWrite,
                    "access-forms");
        }
        if (rest.matches("/[^/]+/validate")
                && "POST".equals(method)) {
            return new Route(RbacSurface.DESIGN,
                    "design:model:update", designWrite,
                    "access-forms");
        }
        if (rest.matches("/[^/]+")
                && "PUT".equals(method)) {
            return new Route(RbacSurface.DESIGN,
                    "design:model:publish", designWrite,
                    "access-forms");
        }
        if (rest.matches("/[^/]+")
                && "DELETE".equals(method)) {
            return new Route(RbacSurface.DESIGN,
                    "design:model:delete", designWrite,
                    "access-forms");
        }
        return null;
    }

    /** API ngoài tiền tố bề mặt nhưng lộ dữ liệu/count/admin. */
    private static Route extraRoute(String path, String method,
                                    boolean write, String user,
                                    Set<String> groups) {
        boolean named = user != null && !user.isBlank();
        boolean workLegacy = named
                && (groups.contains("access-forms")
                        || groups.contains("admin"));
        boolean designRead = RbacSurfaceGate.legacyAllowed(
                RbacSurface.DESIGN, false, user, groups);
        boolean designWrite = RbacSurfaceGate.legacyAllowed(
                RbacSurface.DESIGN, true, user, groups);
        boolean identityAdmin = groups.contains("admin")
                || groups.contains("access-identity-admin");

        // Workspace App runtime là bề mặt Work: list lộ appKey/
        // tên app/trang mẫu nên cần quyền xem việc; ACL từng app/
        // trang vẫn áp sau cổng này (deep-link không thấy = 404).
        // Favorite/homepage là tuỳ chọn cá nhân, cùng quyền xem.
        if (under(path, "/api/workspace-apps")) {
            // List exposes app keys: Work only. Deep runtime page
            // path: design reader reaches controller ACL (404
            // existence-hiding) instead of a surface 403.
            boolean deepRuntime = path.length()
                    > "/api/workspace-apps".length()
                    && path.substring("/api/workspace-apps".length())
                            .split("/").length > 2;
            return new Route(RbacSurface.WORK, "work:task:view",
                    workLegacy, null,
                    deepRuntime
                            ? List.of("design:model:view")
                            : List.of());
        }
        // Search + Reports (count/facet/heat-map): đọc Work,
        // POST là truy vấn. Index rebuild/purge + extractor là
        // ghi Design; trạng thái index lộ count toàn tenant nên
        // là quyền vận hành Hub, không phải quyền xem việc.
        if (under(path, "/api/search") || under(path, "/api/reports")) {
            if (path.contains("/index/status")
                    || path.contains("/index/stats")) {
                return new Route(RbacSurface.HUB, "hub:index:read",
                        RbacSurfaceGate.legacyAllowed(
                                RbacSurface.HUB, false, user, groups),
                        "access-forms");
            }
            if (path.contains("/index/rebuild")
                    && !"GET".equals(method)
                    || path.contains("/index/purge")) {
                return new Route(RbacSurface.DESIGN,
                        "design:model:update", designWrite,
                        "access-modeling-write");
            }
            if (path.contains("/variable-extractors")) {
                return designModel(path, method, write, designRead,
                        designWrite);
            }
            return new Route(RbacSurface.WORK, "work:task:view",
                    workLegacy, "access-forms");
        }
        // Dashboard: count/widget data; readonly chỉ view.
        if (under(path, "/api/dashboards")) {
            String permission = !write
                    ? "dashboard:dashboard:view"
                    : "DELETE".equals(method)
                            ? "dashboard:dashboard:delete"
                            : path.endsWith("/duplicate")
                                    || "/api/dashboards".equals(path)
                                            ? "dashboard:dashboard:create"
                                            : "dashboard:dashboard:update";
            return new Route(RbacSurface.WORK, permission,
                    named && anyRealGroup(groups), null);
        }
        // Model authoring ngoài /api/design (platform-api) và
        // tài liệu (content-api/platform-api content-items).
        if (under(path, "/api/platform-api")) {
            // Runtime model actions la Work (access-forms o
            // controller), authoring PUT/DELETE/GET model la
            // Design; definitions cho Work xem la Work.
            if (!write && (path.contains("document-definitions")
                    || path.contains(
                            "dashboard-component-definitions"))) {
                return new Route(RbacSurface.WORK,
                        "work:task:view", workLegacy,
                        "access-forms");
            }
            if ("POST".equals(method)
                    && (path.endsWith("/evaluate")
                            || path.endsWith("/preview")
                            || path.endsWith("/resolve"))) {
                return new Route(RbacSurface.WORK,
                        "work:task:view", workLegacy,
                        "access-forms");
            }
            if ("POST".equals(method)
                    && (path.endsWith("/execute")
                            || path.endsWith("/test-send")
                            || path.endsWith("/next")
                            || path.contains("/invoke/"))) {
                return new Route(RbacSurface.WORK,
                        "work:task:update", workLegacy,
                        "access-forms");
            }
        }
        if (under(path, "/api/platform-api")
                || under(path, "/api/content-api")) {
            if (path.contains("content-items")
                    || path.contains("folder-items")) {
                String permission = !write
                        ? "work:document:view"
                        : "DELETE".equals(method)
                                ? "work:document:delete"
                                : "work:document:create";
                return new Route(RbacSurface.WORK, permission,
                        named && anyRealGroup(groups), null);
            }
            return designModel(path, method, write, designRead,
                    designWrite);
        }
        // Event/Channel: channel chứa cấu hình kết nối nhạy cảm;
        // webhook theo kênh giữ xác thực riêng của kênh.
        if (under(path, "/api/event-registry")) {
            if (path.contains("/webhooks/")) {
                return null;
            }
            boolean channel = path.contains("/channels");
            String base = channel ? "design:channel:"
                    : "design:event:";
            String permission = base + (!write ? "view"
                    : "DELETE".equals(method) ? "delete" : "update");
            return new Route(RbacSurface.DESIGN, permission,
                    groups.contains(channel ? "access-channels"
                            : "access-events"),
                    channel ? "access-channels" : "access-events");
        }
        // Identity admin/directory + org: admin/secret-adjacent.
        if (under(path, "/api/identity/admin")
                || under(path, "/api/identity/access")) {
            return new Route(RbacSurface.HUB,
                    "identity:provider:admin", identityAdmin,
                    "access-identity-admin");
        }
        if ("/api/identity/users".equals(path)) {
            return new Route(RbacSurface.WORK,
                    "identity:user:view", workLegacy,
                    "access-forms");
        }
        if ("/api/identity/groups".equals(path)) {
            return new Route(RbacSurface.WORK,
                    "identity:group:view", workLegacy,
                    "access-forms");
        }
        if (under(path, "/api/org")) {
            return write
                    ? new Route(RbacSurface.HUB,
                            "identity:provider:admin", identityAdmin,
                            "access-identity-admin")
                    : new Route(RbacSurface.WORK,
                            "identity:org:view",
                            anyRealGroup(groups), "org-reader");
        }
        // Hàng đợi email/test-send/retry là vận hành; tạo
        // approval-link là ghi Work; link theo token giữ riêng.
        if (under(path, "/api/notifications/emails")) {
            return new Route(RbacSurface.HUB,
                    write ? "hub:access:write" : "hub:log:read",
                    named, null);
        }
        if ("/api/notifications/approval-links".equals(path)) {
            return new Route(RbacSurface.WORK, "work:task:update",
                    named, "access-forms");
        }
        return recordRoute(path, method, write, named, designRead,
                designWrite, groups);
    }

    /** Bản ghi/định nghĩa/xuất: ABAC dữ liệu vẫn áp sau cổng này. */
    private static Route recordRoute(String path, String method,
                                     boolean write, boolean named,
                                     boolean designRead,
                                     boolean designWrite,
                                     Set<String> groups) {
        if (under(path, "/api/records/data-access-policies")) {
            return new Route(RbacSurface.HUB, "identity:role:admin",
                    groups.contains("admin"), "admin");
        }
        if (under(path, "/api/records/projection")) {
            if (path.contains("/admin/rebuild")) {
                return new Route(RbacSurface.HUB,
                        "hub:index:rebuild",
                        groups.contains("admin"), "access-hub");
            }
            if (path.contains("/admin/")) {
                return new Route(RbacSurface.HUB, "hub:index:read",
                        groups.contains("admin"), "access-hub");
            }
            return dataRecord("data:record:view", named);
        }
        if (under(path, "/api/records/reconciliation")) {
            return new Route(RbacSurface.HUB, "identity:role:admin",
                    groups.contains("admin"), "admin");
        }
        // Render mẫu in là đọc dữ liệu bản ghi (cổng READ theo
        // hàng áp trong service), không phải authoring Design;
        // người dùng Work có data:record:view phải in được.
        if (under(path, "/api/record-print-templates")
                && path.contains("/render/")) {
            return dataRecord("data:record:view", named);
        }
        // Đọc định nghĩa loại bản ghi là nhu cầu runtime của
        // datatable/Grid trong Page ở Work: người dùng có
        // data:record:view đọc được danh sách đã lọc ABAC theo
        // allowedGroups ở controller; ghi/publish vẫn là
        // authoring Design. Không bổ sung group access-design
        // cho đường đọc dữ liệu này.
        if (under(path, "/api/records/definitions") && !write) {
            return new Route(RbacSurface.DESIGN,
                    "design:model:view", designRead, null,
                    List.of("data:record:view"));
        }
        // Định nghĩa là authoring Design, không phải dữ liệu Work.
        if (under(path, "/api/records/definitions")
                || under(path, "/api/record-actions/definitions")
                || under(path, "/api/record-reports/definitions")
                || under(path, "/api/record-print-templates")
                || under(path, "/api/record-templates")) {
            boolean queryPost = path.endsWith("/preview")
                    || path.endsWith("/validate");
            return designModel(path, method, write && !queryPost,
                    designRead, designWrite);
        }
        if (under(path, "/api/record-actions")) {
            return dataRecord(path.endsWith("/execute")
                    ? "data:record:update" : "data:record:view",
                    named);
        }
        if (under(path, "/api/record-reports")) {
            return dataRecord(path.endsWith("/export")
                    ? "data:record:export" : "data:record:view",
                    named);
        }
        if (under(path, "/api/records")) {
            if (path.endsWith("/export")
                    || path.contains("/excel/export")
                    || path.endsWith("/download")) {
                return dataRecord("data:record:export", named);
            }
            if (path.contains("/excel/import")) {
                return dataRecord("data:record:create", named);
            }
            String permission = !write ? "data:record:view"
                    : "DELETE".equals(method) ? "data:record:delete"
                    : "POST".equals(method)
                            && path.endsWith("/instances")
                                    ? "data:record:create"
                                    : "data:record:update";
            return dataRecord(permission, named);
        }
        return null;
    }

    private static Route dataRecord(String permission,
                                    boolean named) {
        // Không bổ sung group: ABAC theo group thật của caller
        // quyết định từng loại bản ghi sau cổng permission này.
        return new Route(RbacSurface.WORK, permission, named, null);
    }

    private static Route designModel(String path, String method,
                                     boolean write,
                                     boolean designRead,
                                     boolean designWrite) {
        String permission = path.contains("/publish")
                ? "design:model:publish"
                : !write ? "design:model:view"
                : "DELETE".equals(method) ? "design:model:delete"
                : "design:model:update";
        return new Route(RbacSurface.DESIGN, permission,
                write || path.contains("/publish") ? designWrite
                        : designRead,
                write ? "access-modeling-write" : "access-design");
    }

    private static boolean anyRealGroup(Set<String> groups) {
        return groups.stream().anyMatch(g -> g != null
                && !g.isBlank()
                && !"__oidc_no_groups__".equals(g));
    }

    /** POST truy vấn thuần tính là đọc; còn lại theo method. */
    static boolean isWrite(String path, String method) {
        if ("GET".equals(method) || "HEAD".equals(method)
                || "OPTIONS".equals(method)) {
            return false;
        }
        return !("POST".equals(method) && path != null
                && (path.endsWith("/search")
                        || path.endsWith("/query")
                        || path.endsWith("/aggregate")
                        || path.endsWith("/validate")
                        || path.contains("/validate/")
                        || path.startsWith(
                                "/api/service-registry/")
                                && path.endsWith("/test")
                        || path.endsWith("/evaluate")
                        || path.endsWith("/next")
                        || path.endsWith("/audit-trail")));
    }

    /**
     * Đường dẫn cho audit deny: bỏ segment định danh sau các
     * tiền tố nhạy cảm (secret/oauth/token/biến tenant) để audit
     * không chứa secret; không ghi query string.
     */
    static String sanitizedPath(String path) {
        if (path == null) {
            return "";
        }
        String[] parts = path.split("/");
        for (int i = 0; i < parts.length - 1; i++) {
            if (Set.of("secrets", "oauth-clients",
                    "approval-links", "tenant-variables",
                    "variables", "tokens").contains(parts[i])) {
                parts[i + 1] = "{redacted}";
            }
        }
        return String.join("/", parts);
    }

    private static Route surface(RbacSurface surface, String path,
                                 String method, String user,
                                 Set<String> groups,
                                 String augmentedGroup) {
        boolean write = isWrite(path, method);
        return new Route(surface,
                RbacSurfaceGate.permissionForPath(surface, path,
                        write ? method : "GET"),
                RbacSurfaceGate.legacyAllowed(surface, write, user,
                        groups),
                augmentedGroup);
    }

    private static boolean under(String path, String prefix) {
        return path.equals(prefix)
                || path.startsWith(prefix + "/");
    }

    /**
     * Ma loi cua module so huu duong dan: cong RBAC chan truoc
     * controller nhung khong doi contract errorCode da cong bo
     * trong docs (SLA_FORBIDDEN, HUB_FORBIDDEN, ...). Duong
     * khong co ma rieng giu RBAC_FORBIDDEN.
     */
    static String errorCodeFor(String path) {
        if (path == null) {
            return ERR_FORBIDDEN;
        }
        String[][] codes = {
                {"/api/hub", "HUB_FORBIDDEN"},
                {"/api/sla", "SLA_FORBIDDEN"},
                {"/api/forms", "FORM_FORBIDDEN"},
                {"/api/pages", "PAGE_FORBIDDEN"},
                {"/api/work", "WORK_FORBIDDEN"},
                {"/api/modeling", "MODELING_FORBIDDEN"},
                {"/api/service-registry", "SERVICE_FORBIDDEN"},
                {"/api/data-objects", "DATA_OBJECT_FORBIDDEN"},
                {"/api/data-dictionary", "DICTIONARY_FORBIDDEN"},
                {"/api/master-data", "MASTER_DATA_FORBIDDEN"},
                {"/api/event-registry", "EVENT_FORBIDDEN"},
                {"/api/org", "ORG_FORBIDDEN"},
                {"/api/identity", "IDENTITY_FORBIDDEN"},
                {"/api/records", "RECORD_FORBIDDEN"},
                {"/api/notifications", "NOTIFICATION_FORBIDDEN"},
                {"/api/workspace-apps", "WORKSPACE_APP_FORBIDDEN"},
                {"/api/data-graphs", "DATAGRAPH_FORBIDDEN"},
                {"/api/design", "MODEL_FORBIDDEN"},
        };
        for (String[] code : codes) {
            if (under(path, code[0])) {
                return code[1];
            }
        }
        return ERR_FORBIDDEN;
    }

    static Set<String> parseGroups(String header) {
        if (header == null || header.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(header.split(",")).map(String::trim)
                .filter(g -> !g.isEmpty())
                .collect(Collectors.toCollection(
                        LinkedHashSet::new));
    }
}
