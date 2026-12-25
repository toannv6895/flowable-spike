import type {
  RecordTemplateSummary,
  TemplateInstallPreview,
  TemplateInstallResult,
} from '../../api/recordTemplates';

/**
 * Logic thuần màn template (GĐ6 đội D): nhãn theo locale, tóm tắt
 * diff cài, trạng thái nút cài. Chuỗi UI hai ngôn ngữ đặt tại đây
 * chờ integrator đưa vào i18n dùng chung (§7); không mã lỗi thô,
 * không UUID, không tên công nghệ trên màn hình.
 */
export type TemplateLocale = 'vi' | 'en';

const STRINGS = {
  vi: {
    gallery: 'Mẫu có sẵn',
    empty: 'Chưa có mẫu nào',
    loadError: 'Không tải được danh sách mẫu',
    preview: 'Xem trước',
    install: 'Cài đặt',
    installing: 'Đang cài…',
    includeSample: 'Kèm dữ liệu mẫu',
    cloneSuffix: 'Hậu tố nhân bản mã (khi trùng mã)',
    conflict: 'Trùng mã khác nội dung — không ghi đè. Đặt hậu tố để nhân bản.',
    installed: 'Đã cài',
    alreadyInstalled: 'Đã cài trước đó, không thay đổi',
    partial: 'Cài chưa trọn, chạy lại để tiếp tục',
    blocked: 'Bị chặn do trùng mã',
    inProgress: 'Một lần cài khác đang chạy',
    types: 'loại',
    actions: 'hành động',
    screens: 'màn hình',
    sampleRows: 'dòng mẫu',
    requires: 'cần gói',
    create: 'Tạo mới',
    already: 'Đã có',
    merge: 'Hợp nhất quyền',
    deferred: 'Chờ bề mặt liên quan',
    conflictItem: 'Trùng mã',
  },
  en: {
    gallery: 'Templates',
    empty: 'No templates yet',
    loadError: 'Could not load templates',
    preview: 'Preview',
    install: 'Install',
    installing: 'Installing…',
    includeSample: 'Include sample data',
    cloneSuffix: 'Clone suffix (when codes clash)',
    conflict: 'Code clash with different content — never overwritten. Set a suffix to clone.',
    installed: 'Installed',
    alreadyInstalled: 'Already installed, nothing changed',
    partial: 'Partly installed, run again to continue',
    blocked: 'Blocked by a code clash',
    inProgress: 'Another install is running',
    types: 'types',
    actions: 'actions',
    screens: 'screens',
    sampleRows: 'sample rows',
    requires: 'requires',
    create: 'Create',
    already: 'Present',
    merge: 'Merge access',
    deferred: 'Waiting for related surface',
    conflictItem: 'Code clash',
  },
} as const;

export type TemplateStringKey = keyof (typeof STRINGS)['vi'];

export function templateText(
  locale: TemplateLocale,
  key: TemplateStringKey,
): string {
  return STRINGS[locale][key];
}

export function localized(
  labels: Record<string, string>,
  locale: TemplateLocale,
): string {
  return labels[locale] ?? labels.vi ?? labels.en ?? '';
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
    ...(summary.dependsOn?.length
      ? [`${templateText(locale, 'requires')} ${summary.dependsOn.join(', ')}`]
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
  }
}

/** Nút cài chỉ mở khi đã xem trước đúng tuỳ chọn hiện tại và không trùng mã. */
export function canInstall(
  preview: TemplateInstallPreview | null,
  previewSuffix: string,
  currentSuffix: string,
  busy: boolean,
): boolean {
  return (
    !busy &&
    preview !== null &&
    preview.installable &&
    previewSuffix === currentSuffix.trim()
  );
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
  }
}

export function validCloneSuffix(suffix: string): boolean {
  const value = suffix.trim();
  return value === '' || /^_[a-zA-Z][a-zA-Z0-9_]{0,22}$/.test(value);
}
