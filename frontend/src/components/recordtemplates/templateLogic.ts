import type {
  RecordTemplateSummary,
  TemplateInstallPreview,
  TemplateInstallResult,
} from '../../api/recordTemplates';

/**
 * Logic thuần màn mẫu có sẵn: nhãn VI/EN, lọc/sắp xếp catalog,
 * trạng thái gói và điều kiện mở nút cài. Chuỗi UI hai ngôn ngữ đặt
 * tại đây theo pattern hiện có của module; không mã lỗi thô, không
 * UUID, không tên công nghệ trên màn hình.
 */
export type TemplateLocale = 'vi' | 'en';

const STRINGS = {
  vi: {
    gallery: 'Mẫu sẵn',
    galleryHint: 'Xem trước nội dung và quyền trước khi cài.',
    empty: 'Chưa có mẫu nào',
    emptyHint: 'Danh mục mẫu đang trống.',
    noResult: 'Không tìm thấy mẫu phù hợp',
    noResultHint: 'Thử từ khoá khác hoặc xoá bộ lọc.',
    noResultQuery: 'Không có mẫu nào khớp “{0}”.',
    loadError: 'Không tải được danh sách mẫu',
    retry: 'Thử lại',
    loading: 'Đang tải danh sách mẫu…',
    noPermission: 'Bạn không có quyền xem mẫu có sẵn',
    noPermissionHint: 'Liên hệ quản trị không gian làm việc nếu cần quyền này.',
    readOnly: 'Chỉ xem danh mục. Xem trước, lịch sử cài và cài đặt cần quyền cao hơn.',
    previewOnly: 'Bạn xem trước được; cài đặt cần quản trị không gian làm việc.',
    preview: 'Xem trước',
    previewing: 'Đang xem trước…',
    install: 'Cài đặt',
    installing: 'Đang cài…',
    upgradeTo: 'Nâng cấp lên v{0}',
    includeSample: 'Kèm dữ liệu mẫu ({0} dòng)',
    cloneSuffix: 'Mã bản sao (khi trùng mã)',
    cloneSuffixHint: 'Để trống để cài bản chính. Dạng _ten, ví dụ _v2.',
    cloneSuffixInvalid: 'Mã bản sao phải dạng _ten, tối đa 24 ký tự.',
    options: 'Tuỳ chọn cài đặt',
    conflict: 'Có phần trùng mã khác nội dung — không ghi đè. Xem chi tiết bên dưới.',
    installed: 'Đã cài',
    installedVersion: 'Đã cài v{0}',
    cloneInstalled: 'Đã cài bản sao',
    notInstalled: 'Chưa cài',
    alreadyInstalled: 'Đã cài trước đó, không thay đổi',
    partial: 'Cài chưa trọn, chạy lại để tiếp tục',
    blocked: 'Bị chặn, chưa cài gì thêm',
    inProgress: 'Một lần cài khác đang chạy',
    types: 'loại bản ghi',
    actions: 'hành động',
    screens: 'màn hình',
    sampleRows: 'dòng mẫu',
    requires: 'cần gói',
    needsDependency: 'Cần {0}',
    dependencyInstalled: 'Đã cài',
    dependencyMissing: 'Chưa cài',
    create: 'Tạo mới',
    already: 'Đã có',
    merge: 'Hợp nhất quyền',
    deferred: 'Chờ bề mặt liên quan',
    conflictItem: 'Trùng mã',
    upgrade: 'Nâng cấp',
    rollback: 'Hoàn tác nâng cấp',
    rollbackTo: 'Hoàn tác về v{0}',
    rollbackConfirm: 'Định nghĩa sẽ quay về v{0}. Dữ liệu nghiệp vụ đã phát sinh không bị xoá; loại bản ghi và hành động không hạ cấp.',
    rollbackCancel: 'Huỷ',
    rollingBack: 'Đang hoàn tác…',
    rolledBack: 'Đã hoàn tác về bản trước',
    includeDependencies: 'Cài kèm gói phụ thuộc',
    search: 'Tìm theo tên, nghiệp vụ, lĩnh vực…',
    searchLabel: 'Tìm mẫu',
    clearSearch: 'Xoá tìm kiếm',
    clearFilters: 'Xoá bộ lọc',
    all: 'Tất cả',
    application: 'Ứng dụng',
    record: 'Dữ liệu',
    models: 'mô hình',
    personas: 'vai trò người dùng',
    menus: 'menu',
    dependsOn: 'Phụ thuộc',
    upgradeAvailable: 'Có bản mới v{0}',
    openApp: 'Mở ứng dụng',
    openAppFailed: 'Chưa mở được ứng dụng. Thử lại sau.',
    preserved: 'Giữ nguyên phần đã tuỳ biến',
    dependency: 'Gói phụ thuộc',
    model: 'Mô hình',
    app: 'Ứng dụng',
    persona: 'Vai trò người dùng',
    version: 'Phiên bản',
    versionShort: 'v{0}',
    status: 'Trạng thái',
    statusAll: 'Mọi trạng thái',
    statusInstalled: 'Đã cài',
    statusUpgrade: 'Có bản mới',
    statusNotInstalled: 'Chưa cài',
    sort: 'Sắp xếp',
    sortRecommended: 'Đề xuất',
    sortName: 'Tên A–Z',
    sortVersion: 'Phiên bản mới nhất',
    total: '{0} mẫu',
    detail: 'Chi tiết',
    contents: 'Nội dung gói',
    grants: 'quyền dữ liệu',
    reports: 'báo cáo',
    printTemplates: 'mẫu in',
    history: 'Lịch sử cài',
    historyEmpty: 'Chưa có lần cài nào cho mẫu này.',
    historyNote: 'Trạng thái lần cài gần nhất của bản chính và từng bản sao.',
    historyError: 'Chưa tải được lịch sử cài.',
    installedByAdmin: 'Quản trị viên',
    previewToInstall: 'Xem trước để cài',
    previewToUpgrade: 'Xem trước nâng cấp',
    installedLatest: 'Đã cài bản mới nhất.',
    scrollMore: 'Cuộn để xem thêm',
    previewSummary: '{0} hạng mục',
    willRevert: 'sẽ quay về bản trước',
    rollbackPreview: 'Hạng mục sẽ hoàn tác',
    rollbackPreviewLoading: 'Đang xem trước hoàn tác…',
    rollbackBlocked: 'Có hạng mục đã tuỳ biến — hoàn tác bị chặn, chưa đổi gì.',
    rollbackSuffixNote: 'Hoàn tác áp dụng cho bản chính. Xoá mã bản sao để hoàn tác.',
    warningGeneric: 'Có cảnh báo khi cài; xem chi tiết bên dưới.',
    warnReportPrint: 'Báo cáo/mẫu in trong gói chờ bề mặt báo cáo sẵn sàng; phần còn lại cài bình thường.',
    warnModel: 'Mô hình đóng gói chờ bề mặt thiết kế sẵn sàng; phần còn lại cài bình thường.',
    warnAppShell: 'Vỏ ứng dụng/menu chờ bề mặt ứng dụng sẵn sàng; phần còn lại cài bình thường.',
    warnScreen: 'Biểu mẫu/Trang mẫu trong gói chờ bề mặt thiết kế sẵn sàng; phần còn lại cài bình thường.',
    warnDependencyMissing: 'Thiếu gói phụ thuộc hoặc vòng phụ thuộc; không cài được.',
    warnDependencyBelowMin: 'Gói phụ thuộc trong danh mục thấp hơn phiên bản tối thiểu yêu cầu.',
    warnDowngrade: 'Bản trong danh mục thấp hơn bản đang cài; không hạ cấp.',
    warnRollbackLedger: 'Hoàn tác cần kho dữ liệu của sổ hạng mục.',
    previewFirst: 'Xem trước trước khi cài.',
    previewStale: 'Tuỳ chọn đã đổi — xem trước lại trước khi cài.',
    previewResult: 'Kết quả xem trước',
    actionFailed: 'Thao tác chưa thực hiện được. Thử lại sau.',
    installFailed: 'Cài đặt chưa thực hiện được. Thử lại sau.',
    domain: 'Lĩnh vực',
    kind: 'Loại gói',
    type: 'Loại bản ghi',
    action: 'Hành động',
    policy: 'Quyền dữ liệu',
    surfaceAccess: 'Quyền bề mặt',
    report: 'Báo cáo',
    printTemplate: 'Mẫu in',
    form: 'Biểu mẫu',
    page: 'Trang mẫu',
    approval: 'Phê duyệt',
    sample: 'Dữ liệu mẫu',
    skipped: 'Bỏ qua',
    failed: 'Chưa trọn',
    created: 'Đã tạo',
    merged: 'Đã hợp nhất',
    upgraded: 'Đã nâng cấp',
  },
  en: {
    gallery: 'Templates',
    galleryHint: 'Preview contents and access before installing.',
    empty: 'No templates yet',
    emptyHint: 'The template catalog is empty.',
    noResult: 'No matching templates',
    noResultHint: 'Try another keyword or clear the filters.',
    noResultQuery: 'No template matches “{0}”.',
    loadError: 'Could not load templates',
    retry: 'Retry',
    loading: 'Loading templates…',
    noPermission: 'You do not have access to templates',
    noPermissionHint: 'Ask a workspace administrator if you need this access.',
    readOnly: 'Catalog only. Preview, install history and installing need higher access.',
    previewOnly: 'You can preview; installing needs a workspace administrator.',
    preview: 'Preview',
    previewing: 'Previewing…',
    install: 'Install',
    installing: 'Installing…',
    upgradeTo: 'Upgrade to v{0}',
    includeSample: 'Include sample data ({0} rows)',
    cloneSuffix: 'Clone code (when codes clash)',
    cloneSuffixHint: 'Leave empty for the main copy. Form _name, e.g. _v2.',
    cloneSuffixInvalid: 'Clone code must look like _name, at most 24 characters.',
    options: 'Install options',
    conflict: 'Some parts clash with different content — nothing is overwritten. See details below.',
    installed: 'Installed',
    installedVersion: 'Installed v{0}',
    cloneInstalled: 'Clone installed',
    notInstalled: 'Not installed',
    alreadyInstalled: 'Already installed, nothing changed',
    partial: 'Partly installed, run again to continue',
    blocked: 'Blocked, nothing more was installed',
    inProgress: 'Another install is running',
    types: 'record types',
    actions: 'actions',
    screens: 'screens',
    sampleRows: 'sample rows',
    requires: 'requires',
    needsDependency: 'Needs {0}',
    dependencyInstalled: 'Installed',
    dependencyMissing: 'Not installed',
    create: 'Create',
    already: 'Present',
    merge: 'Merge access',
    deferred: 'Waiting for related surface',
    conflictItem: 'Code clash',
    upgrade: 'Upgrade',
    rollback: 'Roll back upgrade',
    rollbackTo: 'Roll back to v{0}',
    rollbackConfirm: 'Definitions return to v{0}. Business data already created is kept; record types and actions are not downgraded.',
    rollbackCancel: 'Cancel',
    rollingBack: 'Rolling back…',
    rolledBack: 'Rolled back to the previous version',
    includeDependencies: 'Install dependencies too',
    search: 'Search by name, business area, domain…',
    searchLabel: 'Search templates',
    clearSearch: 'Clear search',
    clearFilters: 'Clear filters',
    all: 'All',
    application: 'Application',
    record: 'Data',
    models: 'models',
    personas: 'user roles',
    menus: 'menus',
    dependsOn: 'Depends on',
    upgradeAvailable: 'Update available v{0}',
    openApp: 'Open application',
    openAppFailed: 'Could not open the application. Try again later.',
    preserved: 'Customised parts kept unchanged',
    dependency: 'Dependency',
    model: 'Model',
    app: 'Application',
    persona: 'User role',
    version: 'Version',
    versionShort: 'v{0}',
    status: 'Status',
    statusAll: 'All statuses',
    statusInstalled: 'Installed',
    statusUpgrade: 'Update available',
    statusNotInstalled: 'Not installed',
    sort: 'Sort',
    sortRecommended: 'Recommended',
    sortName: 'Name A–Z',
    sortVersion: 'Newest version',
    total: '{0} templates',
    detail: 'Details',
    contents: 'Package contents',
    grants: 'access grants',
    reports: 'reports',
    printTemplates: 'print templates',
    history: 'Install history',
    historyEmpty: 'No installs yet for this template.',
    historyNote: 'Latest install state of the main copy and each clone.',
    historyError: 'Install history could not be loaded.',
    installedByAdmin: 'Administrator',
    previewToInstall: 'Preview to install',
    previewToUpgrade: 'Preview upgrade',
    installedLatest: 'Latest version installed.',
    scrollMore: 'Scroll for more',
    previewSummary: '{0} items',
    willRevert: 'will return to the previous version',
    rollbackPreview: 'Items that will roll back',
    rollbackPreviewLoading: 'Previewing rollback…',
    rollbackBlocked: 'Some items were customised — rollback is blocked, nothing changed.',
    rollbackSuffixNote: 'Rollback applies to the main copy. Clear the clone code to roll back.',
    warningGeneric: 'There is an install warning; see details below.',
    warnReportPrint: 'Reports/print templates in the package wait for the report surface; the rest installs normally.',
    warnModel: 'Packaged models wait for the design surface; the rest installs normally.',
    warnAppShell: 'The application shell/menu waits for the app surface; the rest installs normally.',
    warnScreen: 'Forms/page templates in the package wait for the design surface; the rest installs normally.',
    warnDependencyMissing: 'A dependency is missing or circular; cannot install.',
    warnDependencyBelowMin: 'The catalog dependency is below the required minimum version.',
    warnDowngrade: 'The catalog version is older than the installed one; no downgrade.',
    warnRollbackLedger: 'Rollback needs the item ledger store.',
    previewFirst: 'Preview before installing.',
    previewStale: 'Options changed — preview again before installing.',
    previewResult: 'Preview result',
    actionFailed: 'That action could not be completed. Try again later.',
    installFailed: 'Install could not be completed. Try again later.',
    domain: 'Domain',
    kind: 'Package type',
    type: 'Record type',
    action: 'Action',
    policy: 'Data access',
    surfaceAccess: 'Surface access',
    report: 'Report',
    printTemplate: 'Print template',
    form: 'Form',
    page: 'Page template',
    approval: 'Approval',
    sample: 'Sample data',
    skipped: 'Skipped',
    failed: 'Incomplete',
    created: 'Created',
    merged: 'Merged',
    upgraded: 'Upgraded',
  },
} as const;

export type TemplateStringKey = keyof (typeof STRINGS)['vi'];

export function templateText(
  locale: TemplateLocale,
  key: TemplateStringKey,
  ...params: (string | number)[]
): string {
  let text: string = STRINGS[locale][key];
  params.forEach((param, index) => {
    text = text.replace(`{${index}}`, String(param));
  });
  return text;
}

export function localized(
  labels: Record<string, string> | undefined,
  locale: TemplateLocale,
): string {
  if (!labels) return '';
  return labels[locale] ?? labels.vi ?? labels.en ?? '';
}

/** Bỏ dấu để tìm "ke toan" ra "Kế toán"; hiển thị giữ nguyên văn. */
export function foldText(value: string): string {
  return value
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .toLowerCase();
}

export function summaryLine(
  summary: RecordTemplateSummary,
  locale: TemplateLocale,
): string {
  return [
    `${summary.typeCount} ${templateText(locale, 'types')}`,
    `${summary.actionCount} ${templateText(locale, 'actions')}`,
    `${summary.screenCount ?? 0} ${templateText(locale, 'screens')}`,
    `${summary.sampleRowCount} ${templateText(locale, 'sampleRows')}`,
    ...((summary.modelCount ?? 0) > 0
      ? [`${summary.modelCount} ${templateText(locale, 'models')}`]
      : []),
    ...((summary.personaCount ?? 0) > 0
      ? [`${summary.personaCount} ${templateText(locale, 'personas')}`]
      : []),
    ...((summary.menuCount ?? 0) > 0
      ? [`${summary.menuCount} ${templateText(locale, 'menus')}`]
      : []),
  ].join(' · ');
}

export function itemActionLabel(
  action: TemplateInstallPreview['items'][number]['action'],
  locale: TemplateLocale,
): string {
  switch (action) {
    case 'CREATE':
      return templateText(locale, 'create');
    case 'ALREADY_INSTALLED':
      return templateText(locale, 'already');
    case 'MERGE':
      return templateText(locale, 'merge');
    case 'DEFERRED':
      return templateText(locale, 'deferred');
    case 'CONFLICT':
      return templateText(locale, 'conflictItem');
    case 'UPGRADE':
      return templateText(locale, 'upgrade');
  }
}

const ITEM_KIND_KEYS: Record<string, TemplateStringKey> = {
  DEPENDENCY: 'dependency',
  TYPE: 'type',
  ACTION: 'action',
  POLICY: 'policy',
  SURFACE_ACCESS: 'surfaceAccess',
  REPORT: 'report',
  PRINT_TEMPLATE: 'printTemplate',
  FORM: 'form',
  PAGE: 'page',
  APPROVAL: 'approval',
  MODEL: 'model',
  APP: 'app',
  PERSONA: 'persona',
  SAMPLE: 'sample',
};

export function itemKindLabel(
  kind: string,
  locale: TemplateLocale,
): string {
  const key = ITEM_KIND_KEYS[kind];
  return key ? templateText(locale, key) : '';
}

export function upgradeAvailable(
  summary: RecordTemplateSummary,
): boolean {
  return (
    summary.installedVersion != null &&
    summary.installedVersion < summary.version
  );
}

export type TemplateKindFilter = 'all' | 'application' | 'record';
export type TemplateStatusFilter =
  | 'all' | 'installed' | 'upgrade' | 'notInstalled';
export type TemplateSort = 'recommended' | 'name' | 'version';

/** Phụ thuộc chưa thoả (chưa cài hoặc thấp hơn tối thiểu). */
export function missingDependencies(
  summary: RecordTemplateSummary,
  catalog: RecordTemplateSummary[],
): { templateKey: string; minVersion: number }[] {
  const byKey = new Map(catalog.map((t) => [t.templateKey, t]));
  return (summary.dependsOn ?? []).filter((dep) => {
    const installed = byKey.get(dep.templateKey)?.installedVersion;
    return installed == null || installed < dep.minVersion;
  });
}

export function matchesStatus(
  summary: RecordTemplateSummary,
  status: TemplateStatusFilter,
): boolean {
  switch (status) {
    case 'all':
      return true;
    case 'installed':
      return summary.installedVersion != null
        && !upgradeAvailable(summary);
    case 'upgrade':
      return upgradeAvailable(summary);
    case 'notInstalled':
      return summary.installedVersion == null;
  }
}

/** Lọc catalog theo từ khoá (bỏ dấu, hai ngôn ngữ) + loại + trạng thái. */
export function filterTemplates(
  templates: RecordTemplateSummary[],
  query: string,
  kind: TemplateKindFilter,
  locale: TemplateLocale,
  options: {
    status?: TemplateStatusFilter;
    sort?: TemplateSort;
  } = {},
): RecordTemplateSummary[] {
  const needle = foldText(query.trim());
  const visible = templates.filter((template) => {
    if (kind !== 'all' && (template.kind ?? 'record') !== kind) {
      return false;
    }
    if (!matchesStatus(template, options.status ?? 'all')) {
      return false;
    }
    if (!needle) return true;
    const haystack = foldText([
      template.labels.vi ?? '',
      template.labels.en ?? '',
      template.descriptions.vi ?? '',
      template.descriptions.en ?? '',
      template.domainLabels.vi ?? '',
      template.domainLabels.en ?? '',
      template.templateKey,
      ...(template.typeKeys ?? []),
    ].join(' '));
    return haystack.includes(needle);
  });
  return sortTemplates(visible, options.sort ?? 'recommended', locale);
}

export function sortTemplates(
  templates: RecordTemplateSummary[],
  sort: TemplateSort,
  locale: TemplateLocale,
): RecordTemplateSummary[] {
  const copy = [...templates];
  switch (sort) {
    case 'name':
      return copy.sort((a, b) => localized(a.labels, locale)
        .localeCompare(localized(b.labels, locale), locale));
    case 'version':
      return copy.sort((a, b) => b.version - a.version
        || localized(a.labels, locale)
          .localeCompare(localized(b.labels, locale), locale));
    case 'recommended':
      // Có bản mới trước, rồi đã cài, rồi chưa cài; trong nhóm theo tên.
      return copy.sort((a, b) => {
        const rank = (t: RecordTemplateSummary) =>
          upgradeAvailable(t) ? 0
            : t.installedVersion != null ? 1 : 2;
        // Thứ tự đề xuất ổn định mọi locale: hạng trạng thái rồi
        // khoá gói, không theo tên đã dịch.
        return rank(a) - rank(b)
          || a.templateKey.localeCompare(b.templateKey);
      });
  }
}

export interface PreviewExpectation {
  templateKey: string;
  version: number;
  cloneSuffix: string;
  includeSample: boolean;
  includeDependencies: boolean;
}

/**
 * Preview chỉ mở khoá cài cho đúng gói + version + tuỳ chọn đã xem
 * trước. Đổi gói sau khi preview gói khác không mở khoá (M1/m2).
 */
export function previewMatches(
  preview: TemplateInstallPreview | null,
  expected: PreviewExpectation,
): boolean {
  return preview !== null
    && preview.templateKey === expected.templateKey
    && preview.version === expected.version
    && (preview.cloneSuffix ?? '') === expected.cloneSuffix.trim()
    && Boolean(preview.previewToken);
}

export function canInstall(
  preview: TemplateInstallPreview | null,
  expected: PreviewExpectation,
  busy: boolean,
): boolean {
  return !busy
    && previewMatches(preview, expected)
    && preview !== null
    && preview.installable;
}

export function resultNotice(
  result: TemplateInstallResult,
  locale: TemplateLocale,
): string {
  switch (result.status) {
    case 'INSTALLED':
      return templateText(locale, 'installed');
    case 'ALREADY_INSTALLED':
      return templateText(locale, 'alreadyInstalled');
    case 'PARTIAL':
      return templateText(locale, 'partial');
    case 'BLOCKED':
      return templateText(locale, 'blocked');
    case 'IN_PROGRESS':
      return templateText(locale, 'inProgress');
    case 'ROLLED_BACK':
      return templateText(locale, 'rolledBack');
  }
}

export function validCloneSuffix(suffix: string): boolean {
  const value = suffix.trim();
  return value === '' || /^_[a-zA-Z][a-zA-Z0-9_]{0,22}$/.test(value);
}

/** Hai bộ tuỳ chọn preview/cài có giống hệt nhau không. */
export function sameExpectation(
  a: PreviewExpectation | null,
  b: PreviewExpectation,
): boolean {
  return a !== null
    && a.templateKey === b.templateKey
    && a.version === b.version
    && a.cloneSuffix.trim() === b.cloneSuffix.trim()
    && a.includeSample === b.includeSample
    && a.includeDependencies === b.includeDependencies;
}

/**
 * CTA chính duy nhất của card, suy từ trạng thái + quyền — dùng
 * chung mọi locale để VI/EN không mâu thuẫn: đã cài bản mới nhất
 * chỉ mở ứng dụng (không bao giờ Install), chưa cài/có bản mới thì
 * vào xem trước trước khi cài (nhãn nói đúng hành vi), không quyền
 * cài thì không CTA.
 */
export type CardCta = 'openApp' | 'previewInstall' | 'previewUpgrade'
  | null;

export function cardCta(
  summary: RecordTemplateSummary,
  canInstall: boolean,
): CardCta {
  if (summary.installedVersion != null
    && !upgradeAvailable(summary)) {
    return summary.appKey ? 'openApp' : null;
  }
  if (!canInstall) return null;
  return upgradeAvailable(summary)
    ? 'previewUpgrade' : 'previewInstall';
}

/** Footer card cố định hai chỉ số mọi trạng thái/locale để so sánh. */
export function cardFooter(
  summary: RecordTemplateSummary,
  locale: TemplateLocale,
): string {
  return `${summary.screenCount ?? 0} ${
    templateText(locale, 'screens')} · ${summary.typeCount} ${
    templateText(locale, 'types')}`;
}

/** Mã định nghĩa thành dạng đọc được khi gói không khai nhãn. */
export function humanizeKey(key: string): string {
  const tail = key.includes('/') ? key.split('/').pop() ?? key : key;
  const words = tail.replace(/[_-]+/g, ' ').trim();
  return words
    ? words.charAt(0).toUpperCase() + words.slice(1) : key;
}

type PreviewItem = TemplateInstallPreview['items'][number];

/**
 * Tên hiển thị hạng mục xem trước: nhãn VI/EN của gói trước, gói
 * phụ thuộc lấy tên gói, còn lại dạng đọc được của mã — không hiện
 * mã thô dạng fin_…/approve_….
 */
export function itemDisplayName(
  item: PreviewItem,
  locale: TemplateLocale,
  packageLabel: (templateKey: string) => string,
): string {
  const label = localized(item.labels, locale);
  if (label) return label;
  if (item.kind === 'DEPENDENCY' || item.kind === 'SAMPLE') {
    return packageLabel(item.key);
  }
  if (item.kind === 'POLICY') {
    return templateText(locale, 'policy');
  }
  return humanizeKey(item.key);
}

const DETAIL_EN: Record<string, string> = {
  'Đã có đúng nội dung gói': 'Already matches the package',
  'Tạo mới và phát hành': '',
  'Tạo hàng đợi duyệt': 'Creates the approval queue',
  'Vai trò người dùng của gói': 'Package user role',
  'Quyền dữ liệu của gói đã có đủ': 'Data-access grants already complete',
  'Chính sách phân quyền chưa sẵn sàng': 'Access policy is not ready',
  'Chờ bề mặt Design sẵn sàng': 'Waiting for the design surface',
  'Chờ bề mặt báo cáo sẵn sàng': 'Waiting for the report surface',
  'Chờ bề mặt mẫu in sẵn sàng': 'Waiting for the print surface',
  'Hàng đợi duyệt chờ bề mặt Work sẵn sàng':
    'Approval queue waits for the work surface',
  'Chờ bề mặt Workspace App sẵn sàng': 'Waiting for the app surface',
  'Tạo mới + deploy qua module sở hữu': 'Creates and deploys',
  'Tạo menu/menu con + placeholder + access':
    'Creates menus and access',
  'Vỏ ứng dụng đã đúng nội dung gói':
    'Application shell already matches',
  'Đã cài từ gói, chưa tuỳ biến, nâng cấp':
    'Installed from package, not customised; will upgrade',
  'Đã cài từ gói, chưa tuỳ biến, nâng cấp lên nội dung mới':
    'Installed from package, not customised; will upgrade',
  'Menu của gói chưa tuỳ biến, nâng cấp; node tự thêm được giữ nguyên':
    'Package menus not customised; will upgrade, added nodes kept',
  'Draft đúng nội dung gói, cài sẽ publish':
    'Draft matches the package; installing publishes it',
  'Gói có phụ thuộc chưa hỗ trợ cài bản sao':
    'Packages with dependencies cannot be cloned yet',
  'Thiếu gói phụ thuộc hoặc vòng phụ thuộc':
    'Missing or circular dependency',
  'Đã tuỳ biến sau nâng cấp, giữ nguyên, không rollback':
    'Customised after upgrade; kept unchanged, no rollback',
  'Loại hạng mục không rollback định nghĩa':
    'This item type does not roll back',
  'Chưa hoàn tác vì hạng mục khác bị chặn':
    'Not rolled back because another item is blocked',
};

const DETAIL_EN_PATTERNS: [RegExp, string][] = [
  [/^Đã cài v(\d+)$/, 'Installed v$1'],
  [/^Sẽ cài trước v(\d+) \(tối thiểu v(\d+)\)$/,
    'Will install first v$1 (minimum v$2)'],
  [/^Sẽ nâng cấp trước lên v(\d+) \(tối thiểu v(\d+)\)$/,
    'Will upgrade first to v$1 (minimum v$2)'],
  [/^Chưa cài gói phụ thuộc \(cần tối thiểu v(\d+)\)$/,
    'Dependency not installed (needs v$1+)'],
  [/^Hợp nhất (\d+) quyền dữ liệu.*$/,
    'Merges $1 data-access grants'],
  [/^(\d+) dòng mẫu$/, '$1 sample rows'],
  [/^Quay về bản gói v(\d+)$/, 'Returns to package v$1'],
  [/^Đã rollback về revision trước \(gói v(\d+)\)$/,
    'Rolled back to the previous revision (package v$1)'],
];

/**
 * Detail từ server (tiếng Việt) dịch sang EN theo mẫu đã biết;
 * mẫu lạ ở EN thì ẩn thay vì hiện câu tiếng Việt cứng/mã thô.
 * Detail nhắc tên nhóm dùng nhãn EN của hạng mục khi có.
 */
export function itemDetailText(
  item: PreviewItem,
  locale: TemplateLocale,
): string {
  const detail = (item.detail ?? '').trim();
  if (!detail) return '';
  if (locale === 'vi') {
    // Tên nhóm đã là tên hạng mục; detail chỉ còn số quyền.
    const groupVi = detail.match(
      /^Nhóm .+ nhận (\d+) quyền bề mặt$/);
    if (groupVi && localized(item.labels, 'vi')) {
      return `Nhận ${groupVi[1]} quyền bề mặt`;
    }
    return detail;
  }
  const group = detail.match(/^Nhóm (.+) nhận (\d+) quyền bề mặt$/);
  if (group) {
    if (localized(item.labels, 'en')) {
      return `Receives ${group[2]} surface permissions`;
    }
    return `Group ${group[1]} receives ${group[2]} surface permissions`;
  }
  if (DETAIL_EN[detail] !== undefined) return DETAIL_EN[detail];
  for (const [pattern, replacement] of DETAIL_EN_PATTERNS) {
    if (pattern.test(detail)) {
      return detail.replace(pattern, replacement);
    }
  }
  if (/trùng mã|tuỳ biến|không ghi đè/.test(detail)) {
    return 'Code clash or customised; kept unchanged';
  }
  if (/chưa sẵn sàng|chờ bề mặt/.test(detail)) {
    return 'Waiting for the owning surface';
  }
  return '';
}

const WARNING_KEYS: Record<string, TemplateStringKey> = {
  REPORT_PRINT_PENDING: 'warnReportPrint',
  MODEL_PENDING: 'warnModel',
  APP_SHELL_PENDING: 'warnAppShell',
  SCREEN_PENDING: 'warnScreen',
  DEPENDENCY_MISSING_OR_CYCLE: 'warnDependencyMissing',
  DEPENDENCY_BELOW_MIN: 'warnDependencyBelowMin',
  DOWNGRADE_BLOCKED: 'warnDowngrade',
  ROLLBACK_NEEDS_LEDGER: 'warnRollbackLedger',
};

/** Cảnh báo server là mã ổn định; UI dịch, mã lạ không hiện thô. */
export function warningText(
  warning: string,
  locale: TemplateLocale,
): string {
  const key = WARNING_KEYS[warning];
  if (key) return templateText(locale, key);
  if (/^[A-Z][A-Z0-9_]+$/.test(warning)) {
    return templateText(locale, 'warningGeneric');
  }
  return locale === 'vi'
    ? warning : templateText(locale, 'warningGeneric');
}

/** Nhóm hạng mục xem trước theo loại, giữ thứ tự xuất hiện. */
export function groupPreviewItems(
  items: PreviewItem[],
): { kind: string; items: PreviewItem[] }[] {
  const groups: { kind: string; items: PreviewItem[] }[] = [];
  for (const item of items) {
    const group = groups.find((g) => g.kind === item.kind);
    if (group) group.items.push(item);
    else groups.push({ kind: item.kind, items: [item] });
  }
  return groups;
}

/** Đếm hạng mục theo hành động cho dòng tóm tắt xem trước. */
export function previewActionCounts(
  items: PreviewItem[],
): { action: PreviewItem['action']; count: number }[] {
  const order: PreviewItem['action'][] = [
    'CONFLICT', 'CREATE', 'UPGRADE', 'MERGE',
    'ALREADY_INSTALLED', 'DEFERRED',
  ];
  return order
    .map((action) => ({
      action,
      count: items.filter((i) => i.action === action).length,
    }))
    .filter((entry) => entry.count > 0);
}

/** Người cài hiển thị thân thiện; mã hệ thống không hiện thô. */
export function installedByLabel(
  installedBy: string | undefined,
  locale: TemplateLocale,
): string {
  const value = (installedBy ?? '').trim();
  if (!value) return '';
  if (/^admin(-\d+)?$/i.test(value) || value === 'system') {
    return templateText(locale, 'installedByAdmin');
  }
  return value;
}
