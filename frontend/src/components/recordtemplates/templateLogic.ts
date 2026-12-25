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
    gallery: 'Mẫu có sẵn',
    galleryHint: 'Xem trước nội dung, quyền và phụ thuộc trước khi cài vào không gian làm việc.',
    empty: 'Chưa có mẫu nào',
    emptyHint: 'Danh mục mẫu đang trống.',
    noResult: 'Không tìm thấy mẫu phù hợp',
    noResultHint: 'Thử từ khoá khác hoặc xoá bộ lọc.',
    loadError: 'Không tải được danh sách mẫu',
    retry: 'Thử lại',
    loading: 'Đang tải danh sách mẫu…',
    noPermission: 'Bạn không có quyền xem mẫu có sẵn',
    noPermissionHint: 'Liên hệ quản trị không gian làm việc nếu cần quyền này.',
    readOnly: 'Chỉ xem — bạn không có quyền cài mẫu.',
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
    grants: 'quyền',
    reports: 'báo cáo',
    printTemplates: 'mẫu in',
    history: 'Lịch sử cài',
    historyEmpty: 'Chưa có lần cài nào cho mẫu này.',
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
    galleryHint: 'Preview contents, access and dependencies before installing into the workspace.',
    empty: 'No templates yet',
    emptyHint: 'The template catalog is empty.',
    noResult: 'No matching templates',
    noResultHint: 'Try another keyword or clear the filters.',
    loadError: 'Could not load templates',
    retry: 'Retry',
    loading: 'Loading templates…',
    noPermission: 'You do not have access to templates',
    noPermissionHint: 'Ask a workspace administrator if you need this access.',
    readOnly: 'Read only — you cannot install templates.',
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
    personas: 'personas',
    menus: 'menus',
    dependsOn: 'Depends on',
    upgradeAvailable: 'Update available v{0}',
    openApp: 'Open application',
    openAppFailed: 'Could not open the application. Try again later.',
    preserved: 'Customised parts kept unchanged',
    dependency: 'Dependency',
    model: 'Model',
    app: 'Application',
    persona: 'Persona',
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
    grants: 'grants',
    reports: 'reports',
    printTemplates: 'print templates',
    history: 'Install history',
    historyEmpty: 'No installs yet for this template.',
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
        return rank(a) - rank(b)
          || localized(a.labels, locale)
            .localeCompare(localized(b.labels, locale), locale);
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
