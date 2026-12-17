// Endpoint/key dùng chung cho Form Engine + Work. Gom tại đây để đổi
// contract backend chỉ sửa một chỗ, không rải chuỗi khắp component.

export const FORM_API_BASE = '/api/forms';
export const WORK_API_BASE = '/api/work';
export const PAGE_API_BASE = '/api/pages';
export const IDENTITY_API_BASE = '/api/identity';

export const SAMPLE_PROCESS_KEY = 'loanApprovalSample';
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
export const DEPLOY_SAMPLE_PROCESS_URL = `${WORK_API_BASE}/sample-process/deploy`;

export const IDENTITY_USERS_URL = `${IDENTITY_API_BASE}/users`;
export const IDENTITY_GROUPS_URL = `${IDENTITY_API_BASE}/groups`;

export const FORM_DEFINITIONS_URL = FORM_API_BASE;
export const formDefinitionUrl = (formKey: string): string =>
  `${FORM_API_BASE}/${encodeURIComponent(formKey)}`;
export const formValidateUrl = (formKey: string): string =>
  `${formDefinitionUrl(formKey)}/validate`;

export const WORK_PROCESS_INSTANCES_URL = `${WORK_API_BASE}/process-instances`;
export const WORK_CASE_INSTANCES_URL = `${WORK_API_BASE}/case-instances`;
export const START_SAMPLE_CASE_URL = `${WORK_API_BASE}/sample-case/start`;

export const processInstanceFormUrl = (instanceId: string): string =>
  `${FORM_API_BASE}/process-instances/${encodeURIComponent(instanceId)}`;
export const processInstanceSubmitUrl = (instanceId: string): string =>
  `${processInstanceFormUrl(instanceId)}/submit`;
export const caseInstanceFormUrl = (instanceId: string): string =>
  `${FORM_API_BASE}/case-instances/${encodeURIComponent(instanceId)}`;
export const caseInstanceSubmitUrl = (instanceId: string): string =>
  `${caseInstanceFormUrl(instanceId)}/submit`;
export const PAGE_DEFINITIONS_URL = PAGE_API_BASE;
export const pageValidateUrl = (pageKey: string): string =>
  `${pageDefinitionUrl(pageKey)}/validate`;
export const workTasksUrl = (mine: boolean): string =>
  mine ? `${WORK_TASKS_URL}?mine=true` : WORK_TASKS_URL;
export const workTasksFilterUrl = (filter: string): string =>
  `${WORK_TASKS_URL}?filter=${encodeURIComponent(filter)}`;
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
export const taskDocumentsUrl = (taskId: string): string =>
  `${taskDetailUrl(taskId)}/documents`;
export const taskDocumentContentUrl = (taskId: string, documentId: string): string =>
  `${taskDocumentsUrl(taskId)}/${encodeURIComponent(documentId)}/content`;
export const taskClaimUrl = (taskId: string): string =>
  `${WORK_TASKS_URL}/${encodeURIComponent(taskId)}/claim`;
export const FILES_URL = FILE_UPLOAD_URL;
// queryTable + export CSV toàn bộ của page (contract backend).
export const QUERY_TABLE_URL = `${FORM_API_BASE}/query-table`;
export const pageExportCsvUrl = (pageKey: string): string =>
  `${pageDataUrl(pageKey)}/export.csv`;
export const fileDeleteUrl = (fileId: string): string => fileDownloadUrl(fileId);
// Action của createInstanceButton/userEventListenerButton (contract backend).
export const CREATE_INSTANCE_ACTION_URL = `${FORM_API_BASE}/actions/create-instance`;
export const USER_EVENT_ACTION_URL = `${FORM_API_BASE}/actions/user-event`;
// Datasource endpoint dùng chung (select/table/serviceButton).
export const SERVICE_REGISTRY_DATASOURCE_URL =
  `${FORM_API_BASE}/datasources/service-registry`;
export const DATA_OBJECT_DATASOURCE_URL =
  `${FORM_API_BASE}/datasources/data-object`;
export const masterDataDatasourceUrl = (collectionKey: string): string =>
  `${FORM_API_BASE}/datasources/master-data/${encodeURIComponent(collectionKey)}`;
// Action publish event nội bộ của actionButton (Channel/Event module).
export const EVENT_PUBLISH_URL = '/api/event-registry/runtime/publish';
