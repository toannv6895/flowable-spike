import { afterEach, describe, expect, it, vi } from 'vitest';
import { classifySubmitUrl } from './env';
import {
  extractFileRefs,
  identityItemsToOptions,
  normalizeFileList,
  normalizeFormDefinitionList,
  normalizeInitialVariables,
  normalizePageDefinition,
  normalizeRuntimeForm,
  normalizeScopeForm,
  normalizeWorkInstances,
  normalizeWorkTasks,
} from './normalize';
import { loanForm } from './schema';




describe('normalize backend payloads', () => {
  it('page definition unwraps content, maps field/title, forces /data endpoint', () => {
    const page = normalizePageDefinition({
      key: 'slaDefinitionsPage',
      version: 2,
      content: {
        name: { vi: 'SLA', en: 'SLA' },
        datasource: { url: '/api/sla/definitions' },
        columns: [
          { field: 'key', title: 'Key', sortable: true },
          { name: 'name', label: { vi: 'Tên', en: 'Name' } },
          'version',
        ],
      },
    }, 'slaDefinitionsPage');
    expect(page?.datasource.url).toBe('/api/pages/slaDefinitionsPage/data');
    expect(page?.columns).toEqual([
      { name: 'key', label: 'Key', sortable: true },
      { name: 'name', label: { vi: 'Tên', en: 'Name' }, sortable: false },
      { name: 'version', label: 'version' },
    ]);
    expect(normalizePageDefinition({ columns: [] }, 'x')).toBeNull();
    expect(normalizePageDefinition(null, 'x')).toBeNull();
  });

  it('runtime form unwraps definition/variables/outcomes', () => {
    const runtime = normalizeRuntimeForm({
      taskId: 't1',
      formKey: 'loanApplication',
      definition: { key: 'loanApplication', name: 'Loan', components: [], outcomes: [] },
      variables: { amount: 10 },
      outcomes: [{ value: 'approve', label: 'Approve', primary: true }],
    });
    expect(runtime.schema?.key).toBe('loanApplication');
    expect(runtime.schema?.outcomes[0].value).toBe('approve');
    expect(runtime.variables).toEqual({ amount: 10 });
  });

  it('work tasks keep dueDate and SLA summary, drop rows without id', () => {
    const tasks = normalizeWorkTasks({
      items: [
        {
          taskId: 't1', name: 'Approve', assignee: 'olivia',
          createTime: '2026-12-15T00:00:00Z', dueDate: '2026-12-15T04:00:00Z',
          processInstanceId: 'p1', formKey: 'loanApplication',
          sla: { state: 'running', completionDue: '2026-12-15T04:00:00Z', reactionDue: null, breached: false },
        },
        { name: 'no id' },
        { taskId: 't2', name: 'No SLA', sla: null },
      ],
    });
    expect(tasks).toHaveLength(2);
    expect(tasks[0].sla?.breached).toBe(false);
    expect(tasks[0].dueDate).toBe('2026-12-15T04:00:00Z');
    expect(tasks[1].sla).toBeNull();
    expect(normalizeWorkTasks({})).toEqual([]);
  });

  it('identity items become options with group: prefix', () => {
    expect(identityItemsToOptions(
      { items: [{ id: 'olivia', label: 'Olivia' }] }, 'user',
    )).toEqual([{ label: 'Olivia', value: 'olivia' }]);
    expect(identityItemsToOptions(
      { items: [{ id: 'approvers', label: 'Approvers' }] }, 'group',
    )).toEqual([{ label: 'Approvers (group)', value: 'group:approvers' }]);
    expect(identityItemsToOptions(null, 'user')).toEqual([]);
  });

  it('file refs extracted from nested variables; initial file value normalized', () => {
    expect(extractFileRefs({
      document: { fileId: 'f1', name: 'a.pdf', size: 12, contentType: 'application/pdf' },
      guarantors: [{ doc: { fileId: 'f2', name: 'b.pdf' } }],
      note: 'f1',
    })).toEqual([
      { fileId: 'f1', name: 'a.pdf', size: 12, contentType: 'application/pdf' },
      { fileId: 'f2', name: 'b.pdf', size: undefined, contentType: undefined },
    ]);
    const initial = normalizeInitialVariables(loanForm, { document: 'file-123' });
    expect(initial.document).toEqual({
      fileId: 'file-123', id: 'file-123', name: 'File',
      value: 'file-123', url: '/api/forms/files/file-123',
    });
  });
});

describe('submit url classification', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });


  it('classifies submit urls', () => {
    expect(classifySubmitUrl('/api/forms/loanApplication/submit')).toBe('form');
    expect(classifySubmitUrl('/api/forms/tasks/t1/submit')).toBe('task');
    expect(classifySubmitUrl('/api/forms/start/loanApprovalSample/submit')).toBe('start');
    expect(classifySubmitUrl('/api/forms/process-instances/p1/submit')).toBe('processScope');
    expect(classifySubmitUrl('/api/forms/case-instances/c1/submit')).toBe('caseScope');
    expect(classifySubmitUrl('/api/work/tasks')).toBeNull();
  });

});


describe('work form scope contract (process/case instance)', () => {
  it('normalizes process/case instance lists from {items}', () => {
    expect(normalizeWorkInstances({
      items: [{
        id: 'p1', processDefinitionKey: 'loanApprovalSample',
        name: 'Loan 1', startTime: '2026-12-15T10:00:00Z',
      }, { processDefinitionKey: 'noId' }],
    }, 'process')).toEqual([{
      id: 'p1', scopeType: 'process', definitionKey: 'loanApprovalSample',
      name: 'Loan 1', startTime: '2026-12-15T10:00:00Z',
      startedBy: null, businessKey: null, status: null, endTime: null,
      sla: null,
    }]);
    expect(normalizeWorkInstances({
      items: [{ id: 'c1', caseDefinitionKey: 'loanCase', name: null, startTime: null }],
    }, 'case')).toEqual([{
      id: 'c1', scopeType: 'case', definitionKey: 'loanCase',
      name: 'loanCase', startTime: null,
      startedBy: null, businessKey: null, status: null, endTime: null,
      sla: null,
    }]);
    // Backend WorkInstanceService trả endTime cho instance đã kết thúc và
    // WorkPanel hiện "Hoàn thành <endTime>": normalize phải giữ nguyên,
    // không được bỏ trường này (hợp đồng đợt 1, test đợt 2 thiếu).
    expect(normalizeWorkInstances({
      items: [{
        id: 'p2', processDefinitionKey: 'loanApprovalSample',
        name: 'Loan done', startTime: '2026-12-15T10:00:00Z',
        endTime: '2026-12-16T10:00:00Z', status: 'completed',
      }],
    }, 'process')[0].endTime).toBe('2026-12-16T10:00:00Z');
    expect(normalizeWorkInstances(null, 'process')).toEqual([]);
    expect(normalizeWorkInstances({ items: 'nope' }, 'case')).toEqual([]);
  });

  it('normalizes scope form payload {scopeType,scopeId,formKey,definition,variables,outcomes}', () => {
    const scope = normalizeScopeForm({
      scopeType: 'case',
      scopeId: 'c1',
      formKey: 'loanApplication',
      definition: {
        key: 'loanApplication',
        name: { vi: 'Đơn vay', en: 'Loan' },
        components: [{ id: 'c1', type: 'text', label: 'Applicant', variable: 'applicant' }],
        outcomes: [{ value: 'approve', label: 'Approve', primary: true }],
      },
      variables: { applicant: 'Olivia' },
      outcomes: [{ value: 'save', label: 'Save', primary: true }],
    });
    expect(scope.scopeType).toBe('case');
    expect(scope.scopeId).toBe('c1');
    expect(scope.formKey).toBe('loanApplication');
    expect(scope.variables).toEqual({ applicant: 'Olivia' });
    expect(scope.schema?.components).toHaveLength(1);
    // outcomes ở lớp ngoài thắng outcomes trong definition.
    expect(scope.schema?.outcomes[0].value).toBe('save');
    expect(normalizeScopeForm(null).schema).toBeNull();
  });

  it('normalizes no-form scope payload (formKey/definition null) as empty', () => {
    const scope = normalizeScopeForm({
      scopeType: 'process',
      scopeId: 'p-noform',
      processInstanceId: 'p-noform',
      processDefinitionKey: 'loanEventProcess',
      formKey: null,
      definition: null,
      variables: { loanId: 'L-1' },
      outcomes: [],
    });
    expect(scope.scopeType).toBe('process');
    expect(scope.scopeId).toBe('p-noform');
    expect(scope.formKey).toBeUndefined();
    expect(scope.schema).toBeNull();
    expect(scope.variables).toEqual({ loanId: 'L-1' });
  });

  it('normalizes form definition list for the builder picker', () => {
    expect(normalizeFormDefinitionList({
      items: [
        { key: 'loanApplication', name: { vi: 'Đơn vay', en: 'Loan' }, version: 3 },
        { key: 'leaveRequest' },
        { name: 'no key' },
      ],
    })).toEqual([
      { key: 'loanApplication', name: { vi: 'Đơn vay', en: 'Loan' }, version: 3 },
      { key: 'leaveRequest', name: 'leaveRequest', version: undefined },
    ]);
    expect(normalizeFormDefinitionList([{ key: 'a', name: 'A' }]))
      .toEqual([{ key: 'a', name: 'A', version: undefined }]);
    expect(normalizeFormDefinitionList(null)).toEqual([]);
  });

  it('gate B: list giữ status/hasDraft, payload cũ không bịa field', () => {
    expect(normalizeFormDefinitionList({ items: [
      { key: 'draftOnly', name: 'Nháp', version: 0,
        status: 'DRAFT', hasDraft: true },
      { key: 'pubDraft', name: 'Pub', version: 2,
        status: 'PUBLISHED', hasDraft: true },
      { key: 'pubClean', name: 'Clean', version: 1,
        status: 'PUBLISHED', hasDraft: false },
      { key: 'legacy', name: 'Legacy', version: 1 },
      { key: 'weird', name: 'Weird', version: 1,
        status: 'ARCHIVED', hasDraft: 'yes' },
    ] })).toEqual([
      { key: 'draftOnly', name: 'Nháp', version: 0,
        status: 'DRAFT', hasDraft: true },
      { key: 'pubDraft', name: 'Pub', version: 2,
        status: 'PUBLISHED', hasDraft: true },
      { key: 'pubClean', name: 'Clean', version: 1,
        status: 'PUBLISHED', hasDraft: false },
      { key: 'legacy', name: 'Legacy', version: 1 },
      { key: 'weird', name: 'Weird', version: 1 },
    ]);
  });

});

describe('work claim/candidates/files contract', () => {
  it('tasks keep candidate users/groups (array, object and string forms)', () => {
    const tasks = normalizeWorkTasks({
      items: [{
        taskId: 't9', name: 'Review', assignee: null,
        candidateUsers: ['olivia', { id: 'bob' }],
        candidateGroups: 'approvers',
      }, { taskId: 't10', name: 'Plain' }],
    });
    expect(tasks[0].candidateUsers).toEqual(['olivia', 'bob']);
    expect(tasks[0].candidateGroups).toEqual(['approvers']);
    expect(tasks[1].candidateUsers).toEqual([]);
    expect(tasks[1].candidateGroups).toEqual([]);
  });

  it('file list normalizes fileId/id and metadata', () => {
    expect(normalizeFileList({
      items: [
        { fileId: 'f1', name: 'a.pdf', size: 10, contentType: 'application/pdf', uploadedBy: 'olivia' },
        { id: 42, name: 'b.png' },
        { name: 'no id' },
      ],
    })).toEqual([
      {
        fileId: 'f1', name: 'a.pdf', size: 10,
        contentType: 'application/pdf', uploadedBy: 'olivia',
        createdAt: undefined,
      },
      {
        fileId: '42', name: 'b.png', size: undefined, contentType: undefined,
        uploadedBy: undefined, createdAt: undefined,
      },
    ]);
    expect(normalizeFileList(null)).toEqual([]);
  });
});
