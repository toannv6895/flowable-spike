import { t as tr } from '../i18n';
// Endpoint/key dùng chung cho Form Engine + Work. Gom tại đây để đổi
// contract backend chỉ sửa một chỗ, không rải chuỗi khắp component.

export const FORM_API_BASE = '/api/forms';
export const WORK_API_BASE = '/api/work';
export const PAGE_API_BASE = '/api/pages';
export const IDENTITY_API_BASE = '/api/identity';

export const SAMPLE_PAGE_KEY = 'slaDefinitionsPage';
export const LOAN_FORM_KEY = 'loanApplication';

export const formSubmitUrl = (formKey: string): string =>
  `${FORM_API_BASE}/${encodeURIComponent(formKey)}/submit`;

export const taskFormUrl = (taskId: string): string =>
  `${FORM_API_BASE}/tasks/${encodeURIComponent(taskId)}`;

export const taskSubmitUrl = (taskId: string): string =>
  `${taskFormUrl(taskId)}/submit`;

export const startFormUrl = (processKey: string): string =>
  `${FORM_API_BASE}/start/${encodeURIComponent(processKey)}`;

export const startSubmitUrl = (processKey: string): string =>
  `${startFormUrl(processKey)}/submit`;

export const pageDefinitionUrl = (pageKey: string): string =>
  `${PAGE_API_BASE}/${encodeURIComponent(pageKey)}`;

export const pageDataUrl = (pageKey: string): string =>
  `${pageDefinitionUrl(pageKey)}/data`;

export const tablePreferenceUrl = (scopeKey: string, componentId: string): string =>
  `/api/table-preferences/${encodeURIComponent(scopeKey)}/${encodeURIComponent(componentId)}`;

export const FILE_UPLOAD_URL = `${FORM_API_BASE}/files`;

export const fileDownloadUrl = (fileId: string): string =>
  `${FILE_UPLOAD_URL}/${encodeURIComponent(fileId)}`;

export const WORK_TASKS_URL = `${WORK_API_BASE}/tasks`;

export const IDENTITY_USERS_URL = `${IDENTITY_API_BASE}/users`;

// List definition có paging (GF-3): picker xin size tối đa backend
// cho phép (500) để không bị cắt ở mặc định 100; response
// {items,total,page,size,start} summary nhẹ, normalize đã nhận dạng này.
export const DEFINITION_LIST_MAX_SIZE = 500;
export const FORM_DEFINITIONS_URL =
  `${FORM_API_BASE}?size=${DEFINITION_LIST_MAX_SIZE}`;
export const formDefinitionUrl = (formKey: string): string =>
  `${FORM_API_BASE}/${encodeURIComponent(formKey)}`;
export const formValidateUrl = (formKey: string): string =>
  `${formDefinitionUrl(formKey)}/validate`;

export const WORK_PROCESS_INSTANCES_URL = `${WORK_API_BASE}/process-instances`;
export const WORK_CASE_INSTANCES_URL = `${WORK_API_BASE}/case-instances`;
export const WORK_INSTANCES_URL = `${WORK_API_BASE}/instances`;
export const WORK_DEFINITIONS_URL = `${WORK_API_BASE}/definitions`;
export const workDefinitionStartUrl = (kind: string, key: string): string =>
  `${WORK_DEFINITIONS_URL}/${encodeURIComponent(kind)}/${encodeURIComponent(key)}/start`;

export const processInstanceFormUrl = (instanceId: string): string =>
  `${FORM_API_BASE}/process-instances/${encodeURIComponent(instanceId)}`;
export const processInstanceSubmitUrl = (instanceId: string): string =>
  `${processInstanceFormUrl(instanceId)}/submit`;
export const caseInstanceFormUrl = (instanceId: string): string =>
  `${FORM_API_BASE}/case-instances/${encodeURIComponent(instanceId)}`;
export const caseInstanceSubmitUrl = (instanceId: string): string =>
  `${caseInstanceFormUrl(instanceId)}/submit`;
export const PAGE_DEFINITIONS_URL =
  `${PAGE_API_BASE}?size=${DEFINITION_LIST_MAX_SIZE}`;
export const pageValidateUrl = (pageKey: string): string =>
  `${pageDefinitionUrl(pageKey)}/validate`;
export const workTasksUrl = (mine: boolean): string =>
  mine ? `${WORK_TASKS_URL}?mine=true` : WORK_TASKS_URL;
export const workTasksFilterUrl = (
  filter: string, start = 0, size = 20, q?: string,
  sort?: string, sla?: string,
): string => `${WORK_TASKS_URL}?filter=${encodeURIComponent(filter)}`
  + `&start=${start}&size=${size}`
  + (q?.trim() ? `&q=${encodeURIComponent(q.trim())}` : '')
  + (sort && sort !== 'default' ? `&sort=${encodeURIComponent(sort)}` : '')
  + (sla && sla !== 'all' ? `&sla=${encodeURIComponent(sla)}` : '');
/** Unified Work inbox (case+process): server search/filter/sort/SLA
 *  + paging with the true total. */
export const workUnifiedInstancesUrl = (
  start = 0, size = 20, q?: string, sort?: string, sla?: string,
  filter?: string,
): string => `${WORK_INSTANCES_URL}?start=${start}&size=${size}`
  + (q?.trim() ? `&q=${encodeURIComponent(q.trim())}` : '')
  + (sort && sort !== 'default' ? `&sort=${encodeURIComponent(sort)}` : '')
  + (sla && sla !== 'all' ? `&sla=${encodeURIComponent(sla)}` : '')
  + (filter && filter !== 'open'
    ? `&filter=${encodeURIComponent(filter)}` : '');
export const workInstancesUrl = (
  kind: 'process' | 'case', start = 0, size = 20, q?: string,
  definitionKey?: string,
): string => `${kind === 'process'
    ? WORK_PROCESS_INSTANCES_URL : WORK_CASE_INSTANCES_URL}`
  + `?start=${start}&size=${size}`
  + (q?.trim() ? `&q=${encodeURIComponent(q.trim())}` : '')
  + (definitionKey?.trim()
    ? `&definitionKey=${encodeURIComponent(definitionKey.trim())}` : '');
export const taskDetailUrl = (taskId: string): string =>
  `${WORK_TASKS_URL}/${encodeURIComponent(taskId)}`;
export const taskActionsUrl = (taskId: string): string =>
  `${taskDetailUrl(taskId)}/actions`;
export const taskSubtasksUrl = (taskId: string): string =>
  `${taskDetailUrl(taskId)}/subtasks`;
export const taskWatchersUrl = (taskId: string): string =>
  `${taskDetailUrl(taskId)}/watchers`;
export const taskCommentsUrl = (taskId: string): string =>
  `${taskDetailUrl(taskId)}/comments`;
export const taskCommentUrl = (taskId: string, commentId: string): string =>
  `${taskCommentsUrl(taskId)}/${encodeURIComponent(commentId)}`;
export const taskDocumentsUrl = (taskId: string): string =>
  `${taskDetailUrl(taskId)}/documents`;
export const taskDocumentContentUrl = (taskId: string, documentId: string): string =>
  `${taskDocumentsUrl(taskId)}/${encodeURIComponent(documentId)}/content`;
export const taskClaimUrl = (taskId: string): string =>
  `${WORK_TASKS_URL}/${encodeURIComponent(taskId)}/claim`;
export const FILES_URL = FILE_UPLOAD_URL;
// queryTable + export CSV toàn bộ của page (contract backend).
export const QUERY_TABLE_URL = `${FORM_API_BASE}/query-table`;
/** Grid backend verbs (group/pivot/export/batch/presence/tree). */
export const GRID_HEADER_VALUES_URL = `${FORM_API_BASE}/grid/header-values`;
export const GRID_PIVOT_URL = `${FORM_API_BASE}/grid/pivot`;
export const GRID_TREE_CHILDREN_URL = `${FORM_API_BASE}/grid/tree-children`;
export const GRID_EXPORT_URL = `${FORM_API_BASE}/grid/export`;
export const GRID_BATCH_EDIT_URL = `${FORM_API_BASE}/grid/batch-edit`;
export const GRID_MASTER_DETAIL_URL = `${FORM_API_BASE}/grid/master-detail`;
export const GRID_PRESENCE_URL = `${FORM_API_BASE}/grid/presence`;
export const GRID_PRESENCE_LIST_URL = `${FORM_API_BASE}/grid/presence/list`;
export const GRID_PRESENCE_RELEASE_URL = `${FORM_API_BASE}/grid/presence/release`;
export const pageExportCsvUrl = (pageKey: string): string =>
  `${pageDataUrl(pageKey)}/export.csv`;
export const fileDeleteUrl = (
  fileId: string, formKey?: string, componentId?: string,
): string => {
  const params = new URLSearchParams();
  if (formKey) params.set('formKey', formKey);
  if (componentId) params.set('componentId', componentId);
  const suffix = params.toString();
  return fileDownloadUrl(fileId) + (suffix ? `?${suffix}` : '');
};
// DOC-06 document gallery query over the content store.
export const GALLERY_URL = `${FORM_API_BASE}/gallery`;
export interface GalleryQueryParams {
  scopeType?: string;
  scopeId?: string;
  definitionKeys?: string[];
  nameLike?: string;
  mimeType?: string;
  maxRows?: number;
}
export const galleryUrl = (query: GalleryQueryParams): string => {
  const params = new URLSearchParams();
  if (query.scopeType) params.set('scopeType', query.scopeType);
  if (query.scopeId) params.set('scopeId', query.scopeId);
  if (query.definitionKeys?.length) {
    params.set('definitionKeys', query.definitionKeys.join(','));
  }
  if (query.nameLike) params.set('nameLike', query.nameLike);
  if (query.mimeType) params.set('mimeType', query.mimeType);
  if (query.maxRows) params.set('maxRows', String(query.maxRows));
  const suffix = params.toString();
  return GALLERY_URL + (suffix ? `?${suffix}` : '');
};
// Action của createInstanceButton/userEventListenerButton (contract backend).
export const CREATE_INSTANCE_ACTION_URL = `${FORM_API_BASE}/actions/create-instance`;
export const USER_EVENT_ACTION_URL = `${FORM_API_BASE}/actions/user-event`;
// Datasource endpoint dùng chung (select/table/serviceButton).
export const SERVICE_REGISTRY_DATASOURCE_URL =
  `${FORM_API_BASE}/datasources/service-registry`;
export const DATA_OBJECT_DATASOURCE_URL =
  `${FORM_API_BASE}/datasources/data-object`;
export const AUTOCOMPLETE_DATASOURCE_URL =
  `${FORM_API_BASE}/datasources/autocomplete`;
export const masterDataDatasourceUrl = (collectionKey: string): string =>
  `${FORM_API_BASE}/datasources/master-data/${encodeURIComponent(collectionKey)}`;
// Action publish event nội bộ của actionButton (Channel/Event module).
export const EVENT_PUBLISH_URL = '/api/event-registry/runtime/publish';

// Work Documents (content service): folder-items qua platform-api,
// thao tác item qua content-api; version/metadata qua platform-api.
export const PLATFORM_API_BASE = '/api/platform-api';
export const CONTENT_API_BASE = '/api/content-api/content-service';
export const FOLDER_ITEMS_URL = `${PLATFORM_API_BASE}/folder-items`;
export const DOCUMENT_DEFINITIONS_URL = `${PLATFORM_API_BASE}/document-definitions`;
export const DOCUMENT_MODELS_URL = `${PLATFORM_API_BASE}/document-models`;
export const documentModelUrl = (key: string): string =>
  `${DOCUMENT_MODELS_URL}/${encodeURIComponent(key)}`;
export const TEMPLATE_MODELS_URL = `${PLATFORM_API_BASE}/template-models`;
export const templateModelUrl = (key: string): string =>
  `${TEMPLATE_MODELS_URL}/${encodeURIComponent(key)}`;
export const TEMPLATE_UPLOAD_ACCEPT = '.docx,.txt';
export const FOLDER_MIME_TYPE = 'inode/directory';
export const DOC_UPLOAD_ACCEPT = '.pdf,.png,.jpg,.jpeg';

export type DocSortField = 'name' | 'lastModified';
export type DocSortOrder = 'asc' | 'desc';

export const folderItemUrl = (
  folderId: string,
  query?: { showFolders?: boolean; sort?: DocSortField; order?: DocSortOrder },
): string => {
  const params = new URLSearchParams();
  if (query?.showFolders !== undefined) {
    params.set('showFolders', String(query.showFolders));
  }
  if (query?.sort) params.set('sort', query.sort);
  if (query?.order) params.set('order', query.order);
  const suffix = params.toString();
  return `${FOLDER_ITEMS_URL}/${encodeURIComponent(folderId)}`
    + (suffix ? `?${suffix}` : '');
};
export const folderDataUrl = (folderId: string): string =>
  `${FOLDER_ITEMS_URL}/${encodeURIComponent(folderId)}/data`;
export const contentItemUrl = (itemId: string): string =>
  `${CONTENT_API_BASE}/content-items/${encodeURIComponent(itemId)}`;
export const contentItemDataUrl = (itemId: string): string =>
  `${contentItemUrl(itemId)}/data`;
export const contentItemCopyUrl = (itemId: string): string =>
  `${contentItemUrl(itemId)}/copy`;
export const contentItemMetadataUrl = (itemId: string): string =>
  `${contentItemUrl(itemId)}/metadata`;
export const platformContentItemUrl = (itemId: string): string =>
  `${PLATFORM_API_BASE}/content-items/${encodeURIComponent(itemId)}`;
export const contentItemNewVersionUrl = (itemId: string): string =>
  `${platformContentItemUrl(itemId)}/new-version`;
export const contentItemVersionsUrl = (itemId: string): string =>
  `${platformContentItemUrl(itemId)}/versions`;
export const contentItemRevertUrl = (itemId: string, targetId: string): string =>
  `${platformContentItemUrl(itemId)}/revert/${encodeURIComponent(targetId)}`;
export const platformContentItemMetadataUrl = (itemId: string): string =>
  `${platformContentItemUrl(itemId)}/metadata`;
// DOC-08 rendition (generate lười + cache phía backend; 404 khi không
// convert được). Item view đã kèm thumbnailUrl/pdfUrl/previewUrl — hai
// hàm này chỉ để suy URL cho reference không mang sẵn rendition fields
// (attachment ref trong form value).
export const contentItemThumbnailUrl = (itemId: string): string =>
  `${platformContentItemUrl(itemId)}/thumbnail`;
export const contentItemPdfUrl = (itemId: string): string =>
  `${platformContentItemUrl(itemId)}/pdf`;
// DOC-10 search [docs query API; UI search trong library là own-decision].
export const CONTENT_QUERY_URL = '/api/content-api/query/content-items';

/** Nhãn Documents qua dictionary (getter để đổi VI/EN không đóng băng). */
export const DOC_LABELS = {
  get title() { return tr('documents.title'); },
  get upload() { return tr('documents.upload'); },
  get uploadHint() { return tr('documents.uploadHint'); },
  get newFolder() { return tr('documents.newFolder'); },
  get downloadAll() { return tr('documents.downloadAll'); },
  get refresh() { return tr('documents.refresh'); },
  get folders() { return tr('documents.folders'); },
  get flat() { return tr('documents.flat'); },
  get sortName() { return tr('documents.sortName'); },
  get sortDate() { return tr('documents.sortDate'); },
  get name() { return tr('documents.name'); },
  get size() { return tr('documents.size'); },
  get createdBy() { return tr('documents.createdBy'); },
  get modified() { return tr('documents.modified'); },
  get empty() { return tr('documents.empty'); },
  get loading() { return tr('documents.loading'); },
  get download() { return tr('documents.download'); },
  get newVersion() { return tr('documents.newVersion'); },
  get rename() { return tr('documents.rename'); },
  get move() { return tr('documents.move'); },
  get copy() { return tr('documents.copy'); },
  get delete() { return tr('documents.delete'); },
  get details() { return tr('documents.details'); },
  get actions() { return tr('documents.actions'); },
  get create() { return tr('documents.create'); },
  get save() { return tr('documents.save'); },
  get cancel() { return tr('documents.cancel'); },
  get destination() { return tr('documents.destination'); },
  get contentType() { return tr('documents.contentType'); },
  get metadata() { return tr('documents.metadata'); },
  get versions() { return tr('documents.versions'); },
  get revert() { return tr('documents.revert'); },
  get addRow() { return tr('documents.addRow'); },
  get key() { return tr('documents.key'); },
  get value() { return tr('documents.value'); },
  get removeRow() { return tr('documents.removeRow'); },
  get close() { return tr('documents.close'); },
  get createForm() { return tr('documents.createForm'); },
  get editForm() { return tr('documents.editForm'); },
  get documentModel() { return tr('documents.documentModel'); },
  get templateModel() { return tr('documents.templateModel'); },
  get template() { return tr('documents.template'); },
  get templateType() { return tr('documents.templateType'); },
  get documentType() { return tr('documents.documentType'); },
  get textType() { return tr('documents.textType'); },
  get variations() { return tr('documents.variations'); },
  get defaultVariation() { return tr('documents.defaultVariation'); },
  get country() { return tr('documents.country'); },
  get language() { return tr('documents.language'); },
  get file() { return tr('documents.file'); },
  get uploadFile() { return tr('documents.uploadFile'); },
  get addVariation() { return tr('documents.addVariation'); },
  get outputFormat() { return tr('documents.outputFormat'); },
  get outputVariable() { return tr('documents.outputVariable'); },
  get documentName() { return tr('documents.documentName'); },
  get word() { return tr('documents.word'); },
  get pdf() { return tr('documents.pdf'); },
  get text() { return tr('documents.text'); },
  get inUse() { return tr('documents.inUse'); },
  get removeTypeTitle() { return tr('documents.removeTypeTitle'); },
  get removeTypeBody() { return tr('documents.removeTypeBody'); },
  get search() { return tr('documents.search'); },
  get filters() { return tr('documents.filters'); },
  get clearFilters() { return tr('documents.clearFilters'); },
  get fileType() { return tr('documents.fileType'); },
  get scope() { return tr('documents.scope'); },
  get scopePersonal() { return tr('documents.scopePersonal'); },
  get scopeCase() { return tr('documents.scopeCase'); },
  get scopeProcess() { return tr('documents.scopeProcess'); },
  get scopeTask() { return tr('documents.scopeTask'); },
  get modifiedFrom() { return tr('documents.modifiedFrom'); },
  get modifiedTo() { return tr('documents.modifiedTo'); },
  get results() { return tr('documents.results'); },
  get loadMore() { return tr('documents.loadMore'); },
  get noPreview() { return tr('documents.noPreview'); },
};
