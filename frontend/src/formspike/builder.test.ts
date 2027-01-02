import { describe, expect, it } from 'vitest';
import { collectPayload, formVariables } from './antdAdapter';
import {
  advancedPaletteItems,
  boundComponents,
  isBusinessPaletteType,
  paletteFor,
  buildSimpleCondition,
  collectVariables,
  createComponent,
  createOutcome,
  duplicateComponent,
  insertComponent,
  isComplexCondition,
  localizedValue,
  diffComponents,
  inspectorTabConfigured,
  isAdvancedPaletteType,
  moveComponent,
  patchSection,
  popularPaletteItems,
  PALETTE,
  parseSimpleCondition,
  removeComponent,
  removeOutcome,
  updateComponent,
  updateOutcome,
  withLocalizedValue,
  ELEMENT_CLASS,
  PALETTE_HIDDEN_TYPES,
  DATA_PRESETS,
  createPresetComponent,
  applyDataPreset,
  dataPresetsFor,
  defaultDataPresetId,
  searchDataPresets,
  STARTER_BLOCKS,
  BUSINESS_MIGRATION,
  PALETTE_BUSINESS_TYPES,
  searchPrebuiltBlocks,
  basicPaletteItems,
  variantPresetsFor,
  currentVariantId,
  applyVariantPreset,
  migrateLegacyPatch,
  searchVariantPresets,
  instantiateBlock,
  makeCustomBlock,
  deployConfigIssues,
} from './builder';
import {
  effectiveComponentType, FormComponent, FormSchema,
  serializeComponentsForBackend,
} from './schema';
import { validateValue } from './validation';

const text = (id: string, variable: string): FormComponent => ({
  id, type: 'text', label: variable, variable,
});

describe('builder: createComponent', () => {
  it('palette covers the required types including display types', () => {
    expect(PALETTE.map((item) => item.type)).toEqual([
      'text', 'textarea', 'number', 'date', 'select', 'radio', 'checkbox',
      'switch', 'file', 'userPicker', 'subform', 'richText', 'queryBuilder',
      'signature',
      'slider', 'password', 'checkboxGroup', 'multiSelect', 'groupOfPeople',
      'panel', 'tabs', 'wizard', 'accordion', 'modal', 'alert',
      'actionButton', 'chart', 'validationPanel',
      'taskList', 'processList', 'caseList', 'queryTable', 'masterDetail',
      'gridData', 'propertyGrid', 'splitter',
      'documentGallery', 'pdfViewer', 'textDisplay', 'textList',
      'blankSpace', 'iframe',
      'image', 'badge', 'progress', 'heading', 'label', 'divider',
      'person', 'dataObjectSelect', 'serviceModelSelect',
      'button', 'link', 'list', 'createInstanceButton',
      'userEventListenerButton', 'expressionButton', 'serviceButton',
      'dataObjectTable', 'serviceModelTable', 'attachmentList',
      'imageGallery', 'datatable', 'kpi', 'scopeDetail', 'work-action',
      'record', 'lookup', 'tagbox', 'treeSelect', 'masked', 'currency',
      'dateRange', 'kanban', 'calendar', 'savedView', 'activityTimeline',
      'approvalChecklist', 'importWizard', 'auditDiff',
      'notificationCenter', 'cardList', 'smartInput', 'barcode',
      'mapPicker', 'unitDuration', 'codeEditor', 'miniChart',
      'orgChart', 'chatThread', 'a11yToolbar', 'navigationBar',
      'recordSummary', 'mediaViewer', 'operationsPanel', 'ledgerHistory',
      'commandBar', 'sidePanel', 'allocationPanel',
      'rating', 'dynamicPanel', 'calculated', 'matrix',
    ]);
    expect(PALETTE).toHaveLength(103);  });

  it('thuật ngữ VI: taskList là Danh sách việc (F6 terminology)', () => {
    const item = PALETTE.find((entry) => entry.type === 'taskList');
    expect(item?.label).toEqual({ vi: 'Danh sách việc', en: 'Task list' });
    expect(item && shortPaletteLabel(item, 'vi')).toBe('Việc');
    const created = createComponent('taskList', []);
    expect(created.columns?.[0].label).toEqual({ vi: 'Việc', en: 'Task' });
  });

  it('creates unique id/variable and type defaults', () => {
    const existing = [text('c2', 'text'), text('c3', 'select')];
    const created = createComponent('text', existing);
    expect(created.variable).toBe('text2');
    expect(existing.map((c) => c.id)).not.toContain(created.id);

    const select = createComponent('select', existing);
    expect(select.variable).toBe('select2');
    expect(select.datasource).toMatchObject({ type: 'static' });

    const picker = createComponent('userPicker', []);
    expect(picker.pickerKind).toBe('userGroup');

    const subform = createComponent('subform', []);
    expect(subform.repeat).toBe(true);
    expect(subform.components).toHaveLength(1);
    expect(subform.components?.[0].id).not.toBe(subform.id);
  });

  it('display components have no variable', () => {
    for (const type of ['heading', 'label', 'divider', 'image', 'badge',
      'progress', 'panel', 'tabs'] as const) {
      const created = createComponent(type, []);
      expect(created.variable).toBeUndefined();
      expect('variable' in created).toBe(false);
    }
  });
});

describe('builder: tree operations', () => {
  const base = [text('c1', 'a'), text('c2', 'b'), text('c3', 'c')];

  it('insertComponent inserts at position and clamps out-of-range index', () => {
    const inserted = insertComponent(base, text('c9', 'x'), 1);
    expect(inserted.map((c) => c.variable)).toEqual(['a', 'x', 'b', 'c']);
    expect(insertComponent(base, text('c9', 'x'), 99).at(-1)?.variable).toBe('x');
    expect(insertComponent(base, text('c9', 'x'), -5)[0].variable).toBe('x');
    expect(base).toHaveLength(3); // không mutate input
  });

  it('moveComponent moves to final position in both directions', () => {
    expect(moveComponent(base, 0, 2).map((c) => c.variable)).toEqual(['b', 'c', 'a']);
    expect(moveComponent(base, 2, 0).map((c) => c.variable)).toEqual(['c', 'a', 'b']);
    expect(moveComponent(base, 1, 1)).toBe(base);
    expect(moveComponent(base, 9, 0)).toBe(base);
    expect(moveComponent(base, 0, 99).map((c) => c.variable)).toEqual(['b', 'c', 'a']);
  });

  it('removeComponent and updateComponent (undefined deletes field)', () => {
    expect(removeComponent(base, 'c2').map((c) => c.variable)).toEqual(['a', 'c']);
    const withRequired = updateComponent(base, 'c1', { required: true });
    expect(withRequired[0].required).toBe(true);
    const cleared = updateComponent(withRequired, 'c1', { required: undefined });
    expect('required' in cleared[0]).toBe(false);
    expect(base[0].required).toBeUndefined();
  });

  it('duplicateComponent inserts copy after original with new id/variable', () => {
    const { components, duplicateId } = duplicateComponent(base, 'c2');
    expect(components.map((c) => c.variable)).toEqual(['a', 'b', 'bCopy', 'c']);
    expect(duplicateId).not.toBe('c2');
    expect(components[2].id).toBe(duplicateId);
    expect(duplicateComponent(base, 'missing').duplicateId).toBeNull();
  });

  it('duplicate subform reassigns child ids but keeps child variables', () => {
    const subform = createComponent('subform', base);
    const withSubform = [...base, subform];
    const { components } = duplicateComponent(withSubform, subform.id);
    const copy = components.at(-1);
    expect(copy?.variable).toBe('itemsCopy');
    expect(copy?.components?.[0].variable).toBe('name');
    expect(copy?.components?.[0].id).not.toBe(subform.components?.[0].id);
    const ids = components.flatMap((c) => [c.id, ...(c.components ?? []).map((k) => k.id)]);
    expect(new Set(ids).size).toBe(ids.length);
  });
});

describe('builder: localized text and simple conditions', () => {
  it('localizedValue/withLocalizedValue keep the other locale', () => {
    expect(localizedValue({ vi: 'Tên', en: 'Name' }, 'en')).toBe('Name');
    expect(localizedValue('Tên', 'en')).toBe('Tên');
    expect(withLocalizedValue({ vi: 'Tên', en: 'Name' }, 'vi', 'Họ tên'))
      .toEqual({ vi: 'Họ tên', en: 'Name' });
    expect(withLocalizedValue('Tên', 'en', 'Name')).toEqual({ vi: 'Tên', en: 'Name' });
  });

  it('parse/build simple condition round-trips with value coercion', () => {
    expect(parseSimpleCondition({ op: 'eq', variable: 'hasDebt', value: true }))
      .toEqual({ variable: 'hasDebt', op: 'eq', value: 'true' });
    expect(buildSimpleCondition({ variable: 'hasDebt', op: 'eq', value: 'true' }))
      .toEqual({ op: 'eq', variable: 'hasDebt', value: true });
    expect(buildSimpleCondition({ variable: 'amount', op: 'gt', value: '100000' }))
      .toEqual({ op: 'gt', variable: 'amount', value: 100000 });
    expect(buildSimpleCondition({ variable: 'channel', op: 'ne', value: 'online' }))
      .toEqual({ op: 'ne', variable: 'channel', value: 'online' });
    expect(buildSimpleCondition({ variable: 'applicant', op: 'notEmpty', value: 'x' }))
      .toEqual({ op: 'notEmpty', variable: 'applicant' });
  });

  it('complex conditions are not simple and stay detectable for preservation', () => {
    const complex = {
      op: 'and' as const,
      conditions: [{ op: 'eq' as const, variable: 'hasDebt', value: true }],
    };
    expect(parseSimpleCondition(complex)).toBeNull();
    expect(isComplexCondition(complex)).toBe(true);
    expect(isComplexCondition('amount > 1')).toBe(true);
    expect(isComplexCondition({ op: 'gte', variable: 'amount', value: 1 })).toBe(true);
    expect(isComplexCondition({ op: 'empty', variable: 'applicant' })).toBe(false);
    expect(isComplexCondition(undefined)).toBe(false);
  });
});

describe('builder: outcomes', () => {
  it('create/update/remove outcome, single primary', () => {
    const outcomes = [
      { value: 'approve', label: 'Approve', primary: true },
      { value: 'reject', label: 'Reject', ignoreValidation: true },
    ];
    const added = createOutcome(outcomes);
    expect(added.value).toBe('outcome3');
    const switched = updateOutcome(outcomes, 1, { primary: true });
    expect(switched[0].primary).toBeUndefined();
    expect(switched[1].primary).toBe(true);
    expect(removeOutcome(outcomes, 0)).toHaveLength(1);
  });

  it('outcome nâng cao: visible/enabled/navigation/style/ignorePayload', () => {
    const outcomes = [{ value: 'approve', label: 'Approve', primary: true }];
    const next = updateOutcome(outcomes, 0, {
      visibleWhen: { op: 'gt', variable: 'amount', value: 0 },
      enabledWhen: { op: 'notEmpty', variable: 'amount' },
      optionalOutcomeFormKey: 'approveExtra',
      navigationUrl: '/work',
      styleClass: 'highlight',
      ignorePayload: true,
    });
    expect(next[0].visibleWhen).toEqual({ op: 'gt', variable: 'amount', value: 0 });
    expect(next[0].navigationUrl).toBe('/work');
    expect(next[0].ignorePayload).toBe(true);
    const cleared = updateOutcome(next, 0, { navigationUrl: undefined });
    expect(cleared[0].navigationUrl).toBeUndefined();
  });
});

describe('adapter: display components', () => {
  const form: FormSchema = {
    key: 'demo',
    name: { vi: 'Demo', en: 'Demo' },
    components: [
      { id: 'c1', type: 'heading', label: { vi: 'Thông tin <b>chung</b>', en: 'General' } },
      { id: 'c2', type: 'label', label: { vi: 'Điền đầy đủ', en: 'Fill in all fields' } },
      { id: 'c3', type: 'divider', label: { vi: 'Chi tiết', en: 'Details' } },
      { id: 'c4', type: 'divider', label: '' },
      text('c5', 'applicant'),
    ],
    outcomes: [{ value: 'submit', label: 'Submit', primary: true }],
  };

  it('display components do not enter submit variables', () => {
    expect(formVariables(form)).toEqual(['applicant']);
    expect(collectPayload(form, { applicant: 'An' }))
      .toEqual({ applicant: 'An' });
  });
});

import {
  canInsertInto,
  componentPath,
  findComponent,
  insertComponentAt,
  moveComponentTo,
  previewDataFromValues,
  reconcilePreviewData,
} from './builder';

describe('builder: nested containers (subform/panel/tabs)', () => {
  const subform: FormComponent = {
    id: 'sub', type: 'subform', label: 'Items', variable: 'items', repeat: true,
    components: [text('a', 'name'), text('b', 'qty')],
  };
  const panel: FormComponent = {
    id: 'pan', type: 'panel', label: 'Panel',
    components: [text('p1', 'panelField')],
  };
  const tabs: FormComponent = {
    id: 'tab', type: 'tabs', label: 'Tabs',
    tabs: [
      { label: 'One', components: [text('t1', 'first')] },
      { label: 'Two', components: [] },
    ],
  };
  const tree = [text('root', 'applicant'), subform, panel, tabs];

  it('find/update/remove work recursively with path addressing', () => {
    expect(findComponent(tree, 'b')?.variable).toBe('qty');
    expect(findComponent(tree, 't1')?.variable).toBe('first');
    expect(componentPath(tree, 't1')).toEqual(['tab', 't1']);
    const updated = updateComponent(tree, 'b', { label: 'Số lượng', required: true });
    expect(findComponent(updated, 'b')).toMatchObject({ label: 'Số lượng', required: true });
    expect(findComponent(tree, 'b')?.required).toBeUndefined();
    const removed = removeComponent(tree, 'a');
    expect(findComponent(removed, 'a')).toBeNull();
    expect(findComponent(removed, 'sub')?.components).toHaveLength(1);
  });

  it('palette insert into subform/panel/tab at position', () => {
    const child = createComponent('number', tree);
    const intoSub = insertComponentAt(tree, child, 'sub', 1);
    expect(findComponent(intoSub, 'sub')?.components?.map((c) => c.id))
      .toEqual(['a', child.id, 'b']);
    const intoTab = insertComponentAt(tree, text('x', 'extra'), 'tab', 0, 1);
    expect(findComponent(intoTab, 'tab')?.tabs?.[1].components.map((c) => c.id))
      .toEqual(['x']);
    const intoPanel = insertComponentAt(tree, text('y', 'more'), 'pan', 99);
    expect(findComponent(intoPanel, 'pan')?.components?.map((c) => c.id))
      .toEqual(['p1', 'y']);
  });

  it('blocks subform/panel/tabs inside subform, allows subform in panel', () => {
    expect(canInsertInto('subform', 'subform')).toBe(false);
    expect(canInsertInto('subform', 'panel')).toBe(false);
    expect(canInsertInto('subform', 'tabs')).toBe(false);
    expect(canInsertInto('subform', 'richText')).toBe(true);
    expect(canInsertInto('panel', 'subform')).toBe(true);
    expect(canInsertInto(null, 'subform')).toBe(true);
    const nested = createComponent('subform', tree);
    expect(insertComponentAt(tree, nested, 'sub', 0)).toBe(tree);
    expect(moveComponentTo(tree, 'pan', 'sub', 0)).toBe(tree);
  });

  it('move reorders inside a container and across containers', () => {
    const reordered = moveComponentTo(tree, 'b', 'sub', 0);
    expect(findComponent(reordered, 'sub')?.components?.map((c) => c.id))
      .toEqual(['b', 'a']);
    const movedOut = moveComponentTo(tree, 'a', null, 0);
    expect(movedOut[0].id).toBe('a');
    expect(findComponent(movedOut, 'sub')?.components?.map((c) => c.id)).toEqual(['b']);
    const intoTab = moveComponentTo(tree, 'root', 'tab', 0, 1);
    expect(findComponent(intoTab, 'tab')?.tabs?.[1].components[0].id).toBe('root');
    // Không thả container vào chính hậu duệ của nó.
    expect(moveComponentTo(tree, 'pan', 'p1', 0)).toBe(tree);
  });

  it('duplicate inside subform renames variable in sibling scope only', () => {
    const { components, duplicateId } = duplicateComponent(tree, 'a');
    const children = findComponent(components, 'sub')?.components ?? [];
    expect(children.map((c) => c.variable)).toEqual(['name', 'nameCopy', 'qty']);
    expect(duplicateId).not.toBe('a');
    const panelDup = duplicateComponent(tree, 'p1');
    expect(findComponent(panelDup.components, 'pan')?.components
      ?.map((c) => c.variable)).toEqual(['panelField', 'panelFieldCopy']);
  });

  it('createComponent defaults for the new types', () => {
    expect(createComponent('richText', []).variable).toBe('richText');
    expect(createComponent('signature', []).variable).toBe('signature');
    expect(createComponent('badge', [])).toMatchObject({ level: 'info' });
    expect(createComponent('badge', []).text).toBeDefined();
    expect(createComponent('progress', []).value).toBe(50);
    expect(createComponent('image', []).src).toContain('data:image/svg+xml');
    expect(createComponent('panel', []).components).toHaveLength(1);
    expect(createComponent('tabs', []).tabs).toHaveLength(2);
  });
});

describe('builder: preview data preservation', () => {
  const schema: FormSchema = {
    key: 'demo', name: 'Demo',
    components: [
      text('c1', 'applicant'),
      { id: 'c2', type: 'number', label: 'Amount', variable: 'amount' },
      {
        id: 'c3', type: 'panel', label: 'Panel',
        components: [text('c3a', 'note')],
      },
      { id: 'c4', type: 'progress', label: 'Done', variable: 'amount' },
    ],
    outcomes: [{ value: 'ok', label: 'OK', primary: true }],
  };
  const data = { applicant: 'An', amount: 100, note: 'hi' };

  it('keeps data when label/required/condition change', () => {
    const edited: FormSchema = {
      ...schema,
      components: updateComponent(schema.components, 'c1', {
        label: 'Người vay mới', required: true,
        visibleWhen: { op: 'notEmpty', variable: 'amount' },
      }),
    };
    expect(reconcilePreviewData(data, schema, edited)).toEqual(data);
  });

  it('drops renamed variable, removed component and type change', () => {
    const renamed: FormSchema = {
      ...schema,
      components: updateComponent(schema.components, 'c1', { variable: 'borrower' }),
    };
    expect(reconcilePreviewData(data, schema, renamed))
      .toEqual({ amount: 100, note: 'hi' });
    const removed: FormSchema = {
      ...schema, components: removeComponent(schema.components, 'c3a'),
    };
    expect(reconcilePreviewData(data, schema, removed))
      .toEqual({ applicant: 'An', amount: 100 });
    const retyped: FormSchema = {
      ...schema,
      components: updateComponent(schema.components, 'c2', { type: 'text' }),
    };
    expect(reconcilePreviewData(data, schema, retyped))
      .toEqual({ applicant: 'An', note: 'hi' });
  });

  it('resets when opening another definition (key change)', () => {
    expect(reconcilePreviewData(data, schema, { ...schema, key: 'other' }))
      .toEqual({});
    expect(reconcilePreviewData(data, null, schema)).toEqual({});
  });

  it('previewDataFromValues keeps only bound flat variables', () => {
    expect(previewDataFromValues(
      { ...data, outcome: 'ok', __super: {}, stray: 1 }, schema,
    )).toEqual(data);
  });
});

describe('builder: wizard/accordion/modal + ignored', () => {
  const form: FormSchema = {
    key: 'parity', name: 'Parity',
    components: [
      {
        id: 'w', type: 'wizard', label: 'Wizard',
        steps: [
          { label: 'Một', components: [text('w1', 'stepOne')] },
          { label: 'Hai', components: [text('w2', 'stepTwo')] },
        ],
      },
      {
        id: 'acc', type: 'accordion', label: 'Accordion',
        sections: [{ label: 'Mục', components: [text('a1', 'sectionField')] }],
      },
      {
        id: 'm', type: 'modal', label: 'Modal',
        components: [text('m1', 'modalField')],
      },
      { id: 'ig', type: 'text', label: 'Ignored', variable: 'scratch', ignored: true },
      { id: 'al', type: 'alert', label: 'Alert', text: 'Hi', level: 'warning' },
      { id: 'ch', type: 'chart', label: 'Chart', chartType: 'line', data: [] },
      { id: 'vp', type: 'validationPanel', label: 'Errors' },
      { id: 'ab', type: 'actionButton', label: 'Run', action: { kind: 'script', script: "x = 1" } },
    ],
    outcomes: [{ value: 'ok', label: 'OK', primary: true }],
  };

  it('bound variables are flat through new containers, ignored/display out', () => {
    expect(boundComponents(form.components).map((ref) => ref.variable))
      .toEqual(['stepOne', 'stepTwo', 'sectionField', 'modalField']);
    expect(boundComponents(form.components, true).map((ref) => ref.variable))
      .toContain('scratch');
    expect(formVariables(form))
      .toEqual(['stepOne', 'stepTwo', 'sectionField', 'modalField']);
    // collectVariables vẫn gồm ignored (điều kiện tham chiếu được).
    expect(collectVariables(form.components)).toContain('scratch');
  });

  it('createComponent defaults for new types', () => {
    const wizard = createComponent('wizard', []);
    expect(wizard.steps).toHaveLength(2);
    expect(wizard.steps?.[0].components[0].variable).toBe('stepField');
    const accordion = createComponent('accordion', []);
    expect(accordion.sections).toHaveLength(2);
    const modal = createComponent('modal', []);
    expect(modal.triggerLabel).toBeDefined();
    expect(modal.components?.[0].variable).toBe('modalField');
    expect(createComponent('slider', [])).toMatchObject({ min: 0, max: 100, step: 1 });
    expect(createComponent('checkboxGroup', []).datasource).toMatchObject({ type: 'static' });
    expect(createComponent('multiSelect', []).datasource).toMatchObject({ type: 'static' });
    expect(createComponent('alert', [])).toMatchObject({ level: 'info' });
    expect(createComponent('actionButton', []).action?.kind).toBe('script');
    expect(createComponent('chart', []).data).toHaveLength(3);
    expect(createComponent('password', []).variable).toBe('password');
  });

  it('insert/move/remove/update/duplicate work inside steps/sections/modal', () => {
    const inserted = insertComponentAt(
      form.components, text('new1', 'extra'), 'w', 0, 1);
    expect(findComponent(inserted, 'new1')?.variable).toBe('extra');
    expect(form.components[0].steps?.[1].components).toHaveLength(1);

    const moved = moveComponentTo(form.components, 'a1', 'm', 0);
    expect(findComponent(moved, 'a1')).not.toBeNull();
    expect(boundComponents(moved).map((ref) => ref.variable))
      .toContain('sectionField');

    const updated = updateComponent(form.components, 'w2', { label: 'Đổi' });
    expect(findComponent(updated, 'w2')?.label).toBe('Đổi');

    const removed = removeComponent(form.components, 'm1');
    expect(findComponent(removed, 'm1')).toBeNull();

    const { components: duplicated, duplicateId } =
      duplicateComponent(form.components, 'w');
    expect(duplicateId).not.toBeNull();
    const copy = findComponent(duplicated, duplicateId!);
    expect(copy?.type).toBe('wizard');
    const ids = copy?.steps?.flatMap((step) => step.components.map((c) => c.id));
    expect(ids).not.toContain('w1');
  });

  it('containers cannot nest inside subform, subform can nest in wizard', () => {
    expect(canInsertInto('subform', 'wizard')).toBe(false);
    expect(canInsertInto('subform', 'modal')).toBe(false);
    expect(canInsertInto('subform', 'accordion')).toBe(false);
    expect(canInsertInto('wizard', 'subform')).toBe(true);
    expect(canInsertInto('modal', 'text')).toBe(true);
    expect(canInsertInto(null, 'chart')).toBe(true);
  });
});

describe('builder: parity +14 defaults', () => {
  it('bound types get unique variable + datasource defaults', () => {
    expect(createComponent('person', []).variable).toBe('person');
    const dataObject = createComponent('dataObjectSelect', []);
    expect(dataObject.variable).toBe('dataObject');
    expect(dataObject.datasource).toMatchObject({ type: 'dataObject' });
    const serviceModel = createComponent('serviceModelSelect', []);
    expect(serviceModel.variable).toBe('serviceModel');
    expect(serviceModel.datasource).toMatchObject({ type: 'serviceRegistry' });
  });

  it('display types have no variable and valid config defaults', () => {
    for (const type of ['button', 'link', 'list', 'createInstanceButton',
      'userEventListenerButton', 'expressionButton', 'serviceButton',
      'dataObjectTable', 'serviceModelTable', 'attachmentList',
      'imageGallery'] as const) {
      const created = createComponent(type, []);
      expect(created.variable).toBeUndefined();
      expect('variable' in created).toBe(false);
      expect(created.label).toMatchObject({
        vi: expect.any(String), en: expect.any(String),
      });
    }
    expect(createComponent('link', []).href).toMatch(/^https:\/\//);
    expect(createComponent('list', []).items).toHaveLength(2);
    expect(createComponent('createInstanceButton', []))
      .toMatchObject({ instanceKind: 'process', definitionKey: '' });
    expect(createComponent('userEventListenerButton', []))
      .toMatchObject({
        planItemDefinitionId: '', caseInstanceIdVariable: 'caseInstanceId',
      });
    expect(createComponent('expressionButton', []).expression)
      .toContain('status');
    expect(createComponent('serviceButton', []).datasource)
      .toMatchObject({ type: 'serviceRegistry' });
    expect(createComponent('dataObjectTable', []).query)
      .toMatchObject({ source: 'dataObject' });
    expect(createComponent('dataObjectTable', []).columns).toHaveLength(2);
    expect(createComponent('serviceModelTable', []).datasource)
      .toMatchObject({ type: 'serviceRegistry' });
    expect(createComponent('attachmentList', []).fileIds).toEqual([]);
    expect(createComponent('imageGallery', []).fileIds).toEqual([]);
  });
});

import {
  componentBreadcrumb, moveSibling, PALETTE_GROUPS, paletteGroupOf,
  paletteIcon, searchPalette, shortPaletteLabel,
} from './builder';

describe('editor UX: palette groups/search, moveSibling, breadcrumb', () => {
  it('mọi palette type thuộc đúng một nhóm, có icon', () => {
    const grouped = PALETTE_GROUPS.flatMap((g) => g.types);
    expect(new Set(grouped).size).toBe(grouped.length);
    expect([...grouped].sort()).toEqual(PALETTE.map((i) => i.type).sort());
    for (const item of PALETTE) {
      expect(paletteIcon(item.type).length).toBeGreaterThan(0);
      expect(PALETTE_GROUPS.some((g) => g.id === paletteGroupOf(item.type))).toBe(true);
    }
  });
  it('nhãn ngắn ô palette lưới vi/en, không dài quá 2 dòng ô', () => {
    for (const item of PALETTE) {
      for (const locale of ['vi', 'en'] as const) {
        const short = shortPaletteLabel(item, locale);
        expect(short.length).toBeGreaterThan(0);
        expect(short.length).toBeLessThanOrEqual(16);
        expect(short).not.toContain('(');
      }
    }
    const signature = PALETTE.find((i) => i.type === 'signature')!;
    expect(shortPaletteLabel(signature, 'vi')).toBe('Chữ ký');
  });
  it('search không dấu theo vi/en/type', () => {
    expect(searchPalette('chu ky').map((i) => i.type)).toContain('signature');
    expect(searchPalette('bảng').length).toBeGreaterThan(2);
    expect(searchPalette('wizard').map((i) => i.type)).toEqual(['wizard', 'importWizard']);
    expect(searchPalette('dropdown').map((i) => i.type)).toContain('select');
    expect(searchPalette('upload').map((i) => i.type)).toContain('file');
    expect(searchPalette('')).toHaveLength(100); // R61 +matrix
    expect(searchPalette('', 'page')).toHaveLength(102);    expect(searchPalette('khong-ton-tai-xyz')).toEqual([]);
  });
  it('moveSibling lên/xuống, biên giữ nguyên, nested đúng scope', () => {
    const a = createComponent('text', []);
    const b = createComponent('number', [a]);
    const c = createComponent('date', [a, b]);
    const list = [a, b, c];
    expect(moveSibling(list, b.id, -1).map((x) => x.id)).toEqual([b.id, a.id, c.id]);
    expect(moveSibling(list, b.id, 1).map((x) => x.id)).toEqual([a.id, c.id, b.id]);
    expect(moveSibling(list, a.id, -1)).toBe(list);
    expect(moveSibling(list, c.id, 1)).toBe(list);
    const panel = createComponent('panel', []);
    const inner1 = createComponent('text', [panel]);
    const inner2 = createComponent('number', [panel, inner1]);
    const withPanel = [{ ...panel, components: [inner1, inner2] }];
    const moved = moveSibling(withPanel, inner2.id, -1);
    expect(moved[0].components?.map((x) => x.id)).toEqual([inner2.id, inner1.id]);
  });
  it('breadcrumb từ gốc tới component lồng nhau', () => {
    const panel = createComponent('panel', []);
    const inner = createComponent('text', [panel]);
    const tree = [{ ...panel, components: [inner] }];
    expect(componentBreadcrumb(tree, inner.id).map((x) => x.id))
      .toEqual([panel.id, inner.id]);
    expect(componentBreadcrumb(tree, null)).toEqual([]);
    expect(componentBreadcrumb(tree, 'khong-co')).toEqual([]);
  });
});

import { canvasDisplayText } from './builder';

describe('wave2 form-page: canvas binding + locale VI palette', () => {
  it('canvas không lộ biến hệ thống thô, hiện người dùng hiện tại', () => {
    expect(canvasDisplayText('Vận hành — {{$currentUser.id}}', 'olivia'))
      .toBe('Vận hành — olivia');
    expect(canvasDisplayText('Tổng {{amount}}', 'olivia')).toBe('Tổng …');
    expect(canvasDisplayText('Không binding', 'olivia')).toBe('Không binding');
  });
  it('nhãn ngắn VI không còn tiếng Anh ngoài thuật ngữ chuẩn', () => {
    const english = ['Palette', 'Canvas', 'Rich text', 'Badge', 'Subform',
      'Tabs', 'Wizard', 'Query table', 'User event', 'Expression',
      'Datasource', 'Validation', 'Checkbox', 'Panel', 'Modal',
      'Accordion', 'Iframe', 'Master-detail', 'Work action'];
    for (const item of PALETTE) {
      expect(english).not.toContain(shortPaletteLabel(item, 'vi'));
    }
  });
});

// ui-3 (FP-EDITOR-GAP): editor điều kiện từng section tabs/wizard/accordion.
describe('wave2 form-page ui-3: patchSection section condition editor', () => {
  const tabs: FormComponent = {
    id: 't1', type: 'tabs', label: 'Tabs',
    tabs: [
      { label: 'Một', components: [text('a', 'flag')] },
      { label: 'Hai', components: [text('b', 'note')],
        visibleWhen: { op: 'eq', variable: 'flag', value: true } },
    ],
  };
  it('sets visibleWhen/enabledWhen/disabled on one tab only, no mutation', () => {
    const patch = patchSection(tabs, 0, {
      visibleWhen: { op: 'eq', variable: 'flag', value: true },
      enabledWhen: { op: 'notEmpty', variable: 'note' },
      disabled: true,
    });
    expect(patch?.tabs?.[0]).toMatchObject({
      visibleWhen: { op: 'eq', variable: 'flag', value: true },
      enabledWhen: { op: 'notEmpty', variable: 'note' },
      disabled: true,
    });
    expect(patch?.tabs?.[1].visibleWhen)
      .toEqual({ op: 'eq', variable: 'flag', value: true });
    expect(tabs.tabs?.[0].visibleWhen).toBeUndefined();
    expect(patch?.steps).toBeUndefined();
    expect(patch?.sections).toBeUndefined();
  });
  it('clears a condition back to undefined and works for wizard/accordion', () => {
    const cleared = patchSection(tabs, 1, { visibleWhen: undefined });
    expect(cleared?.tabs?.[1].visibleWhen).toBeUndefined();
    const wizard: FormComponent = {
      id: 'w1', type: 'wizard', label: 'W',
      steps: [{ label: 'Bước', components: [] }],
    };
    expect(patchSection(wizard, 0, { disabled: true })?.steps?.[0].disabled)
      .toBe(true);
    const acc: FormComponent = {
      id: 'ac1', type: 'accordion', label: 'A',
      sections: [{ label: 'Mục', components: [] }],
    };
    expect(patchSection(acc, 0, {
      enabledWhen: { op: 'eq', variable: 'flag', value: false },
    })?.sections?.[0].enabledWhen)
      .toEqual({ op: 'eq', variable: 'flag', value: false });
  });
  it('returns null for non-section component or bad index', () => {
    expect(patchSection(text('x', 'v'), 0, { disabled: true })).toBeNull();
    expect(patchSection(tabs, 5, { disabled: true })).toBeNull();
    expect(patchSection(tabs, -1, { disabled: true })).toBeNull();
  });
});

describe('builder: palette Cơ bản/Nâng cao (UI loop v7.4 pilot)', () => {
  it('Phổ biến Form 12 / Page 13 (R119 +Toolbar), không trùng Nâng cao', () => {
    for (const modelType of ['form', 'page'] as const) {
      const popular = popularPaletteItems(modelType);
      expect(popular).toHaveLength(modelType === 'page' ? 13 : 12);
      expect(popular.some((item) => isAdvancedPaletteType(item.type))).toBe(false);
    }
  });

  it('R119 Toolbar là root control: Cơ bản + Phổ biến Page + tìm toolbar', () => {
    expect(basicPaletteItems('page').map((i) => i.type))
      .toContain('commandBar');
    expect(popularPaletteItems('page').map((i) => i.type))
      .toContain('commandBar');
    expect(isAdvancedPaletteType('commandBar')).toBe(false);
    expect(searchPalette('toolbar', 'page').map((i) => i.type))
      .toContain('commandBar');
    expect(searchPalette('thanh cong cu', 'form').map((i) => i.type))
      .toContain('commandBar');
    const created = createComponent('commandBar', []);
    expect(created.commandBar?.variant).toBe('toolbar');
    expect(created.commandBar?.items?.some(
      (item) => item.kind === 'search')).toBe(true);
  });

  it('nhóm Nâng cao Form/Page đủ 16 (R119 Toolbar về Cơ bản)', () => {
    expect(advancedPaletteItems('form')).toHaveLength(16);
    expect(advancedPaletteItems('page')).toHaveLength(16);
    expect(advancedPaletteItems('form').map((item) => item.type))
      .toContain('codeEditor');
  });

  it('R52 bỏ tab Nghiệp vụ: type cũ còn trong registry, không lẫn Cơ bản', () => {
    expect(paletteFor('page')).toHaveLength(102);
    expect(paletteFor('form')).toHaveLength(100);
    expect(PALETTE_BUSINESS_TYPES).toHaveLength(24);
    for (const modelType of ['form', 'page'] as const) {
      expect(popularPaletteItems(modelType)
        .some((item) => isBusinessPaletteType(item.type))).toBe(false);
      expect(PALETTE_BUSINESS_TYPES).toContain('record');
      expect(basicPaletteItems(modelType)
        .some((item) => isBusinessPaletteType(item.type))).toBe(false);
    }
  });

  it('R52 phân loại migrate đủ 24 type nghiệp vụ a/b/c', () => {
    expect(PALETTE_BUSINESS_TYPES).toHaveLength(24);
    for (const type of PALETTE_BUSINESS_TYPES) {
      expect(BUSINESS_MIGRATION[type]?.target).toBeTruthy();
      expect(BUSINESS_MIGRATION[type]?.keywords).toBeTruthy();
    }
    const counts = { prebuilt: 0, user: 0, root: 0 };
    for (const type of PALETTE_BUSINESS_TYPES) {
      counts[BUSINESS_MIGRATION[type]!.disposition] += 1;
    }
    expect(counts).toEqual({ prebuilt: 11, user: 12, root: 1 });
    // Definition cũ vẫn tạo/render type nghiệp vụ (không xoá type).
    expect(createComponent('taskList', []).type).toBe('taskList');
    expect(createComponent('record', []).type).toBe('record');
  });

  it('R52 tìm từ khoá nghiệp vụ cũ ra block Làm sẵn', () => {
    expect(searchPrebuiltBlocks('hồ sơ').map((b) => b.id))
      .toContain('record-summary');
    expect(searchPrebuiltBlocks('phê duyệt').map((b) => b.id))
      .toContain('approval-record');
    expect(searchPrebuiltBlocks('danh sách việc').map((b) => b.id))
      .toContain('task-list-basic');
    expect(searchPrebuiltBlocks('tien do sla').map((b) => b.id))
      .toContain('progress-sla');
    expect(searchPrebuiltBlocks('đính kèm').map((b) => b.id))
      .toContain('documents-attachment');
    expect(searchPrebuiltBlocks('')).toEqual([]);
    expect(searchPrebuiltBlocks('xyzqq')).toEqual([]);
  });
});

describe('builder: chấm tab inspector đã cấu hình (UI loop R17)', () => {
  it('component trống không chấm tab nào', () => {
    const c = text('a', 'a');
    for (const tab of ['basic', 'condition', 'validation', 'datasource',
      'event', 'style', 'advanced'] as const) {
      expect(inspectorTabConfigured(c, tab)).toBe(false);
    }
  });
  it('chấm đúng tab có cấu hình', () => {
    const c: FormComponent = {
      ...text('a', 'a'), required: true, disabled: true,
      style: { align: 'center' },
      visibleWhen: 'b == 1',
    };
    expect(inspectorTabConfigured(c, 'validation')).toBe(true);
    expect(inspectorTabConfigured(c, 'advanced')).toBe(true);
    expect(inspectorTabConfigured(c, 'style')).toBe(true);
    expect(inspectorTabConfigured(c, 'condition')).toBe(true);
    expect(inspectorTabConfigured(c, 'event')).toBe(false);
    expect(inspectorTabConfigured(c, 'datasource')).toBe(false);
  });
});

describe('builder: diff modal Thay đổi (UI loop R18)', () => {
  it('sửa trường con không đếm trùng container cha', () => {
    const before: FormComponent[] = [{
      id: 'p', type: 'panel', label: 'Nhóm',
      components: [text('a', 'a')],
    }];
    const after: FormComponent[] = [{
      id: 'p', type: 'panel', label: 'Nhóm',
      components: [{ ...text('a', 'a'), label: 'Họ tên' }, text('b', 'b')],
    }];
    const diff = diffComponents(before, after);
    expect(diff.changed.map((c) => c.after.id)).toEqual(['a']);
    expect(diff.added.map((c) => c.id)).toEqual(['b']);
    expect(diff.removed).toEqual([]);
  });
  it('đổi nhãn panel và xoá trường đều thấy', () => {
    const before: FormComponent[] = [{
      id: 'p', type: 'panel', label: 'Nhóm', components: [text('a', 'a')],
    }];
    const after: FormComponent[] = [{
      id: 'p', type: 'panel', label: 'Thông tin', components: [],
    }];
    const diff = diffComponents(before, after);
    expect(diff.changed.map((c) => c.after.id)).toEqual(['p']);
    expect(diff.removed.map((c) => c.id)).toEqual(['a']);
  });
});


describe('builder: R45 mô hình 4 lớp primitive/preset/block/plugin', () => {
  it('phân loại đủ 103 type, primitive trong khoảng 25-35', () => {
    const counts = { primitive: 0, preset: 0, composite: 0, legacy: 0 };
    for (const item of PALETTE) {
      const cls = ELEMENT_CLASS[item.type];
      expect(cls, item.type).toBeDefined();
      counts[cls] += 1;
    }
    expect(counts.primitive).toBeGreaterThanOrEqual(25);
    expect(counts.primitive).toBeLessThanOrEqual(35);
    expect(counts.preset + counts.composite + counts.legacy)
      .toBe(103 - counts.primitive); // R61 +matrix
  });
  it('preset tạo primitive + cấu hình, không tạo type specific', () => {
    const cccd = createPresetComponent('cccd', []);
    expect(cccd.type).toBe('text');
    expect(cccd.masked?.mask).toBe('0000 0000 0000');
    expect(cccd.validations?.[0].pattern).toBe('^\\d{12}$');
    expect(cccd.required).toBe(true);
    const amount = createPresetComponent('loanAmount', []);
    expect(amount.type).toBe('number');
    expect(amount.currency?.code).toBe('VND');
    expect(amount.validations?.[0]).toMatchObject(
      { type: 'min', value: 1000000 });
    const name = createPresetComponent('borrowerName', []);
    expect(name.type).toBe('text');
    expect(name.variable).toBe('borrowerName');
  });
  it('áp preset trong properties chỉ điền cấu hình, giữ id/biến', () => {
    const base = createComponent('text', []);
    const patch = applyDataPreset(base, 'phone');
    expect(patch.dataPreset).toBe('phone');
    expect(patch.validations?.[0].pattern).toBe('^0\\d{9}$');
    expect(patch.id).toBeUndefined();
    expect(patch.variable).toBeUndefined();
  });
  it('type preset/legacy ẩn khỏi palette nhưng vẫn tạo/render được', () => {
    expect(PALETTE_HIDDEN_TYPES).toContain('currency');
    expect(PALETTE_HIDDEN_TYPES).toContain('masked');
    // Legacy alias: định nghĩa cũ type currency vẫn tạo được.
    expect(createComponent('currency', []).type).toBe('currency');
    expect(DATA_PRESETS.every((preset) =>
      ['text', 'number', 'date', 'select'].includes(preset.baseType)))
      .toBe(true);
  });
  it('R46 Loại ở properties: đủ lựa chọn từng control gốc', () => {
    expect(dataPresetsFor('text').map((p) => p.label.vi)).toEqual(
      ['Cơ bản', 'Họ tên người vay', 'CCCD', 'Số điện thoại',
        'Email', 'Mật khẩu']);
    expect(dataPresetsFor('number').map((p) => p.label.vi)).toEqual(
      ['Số', 'Số tiền vay', 'Tiền tệ', 'Phần trăm']);
    expect(dataPresetsFor('date').map((p) => p.label.vi)).toEqual(
      ['Ngày', 'Khoảng ngày']);
    expect(dataPresetsFor('select').map((p) => p.label.vi)).toEqual(
      ['Chọn một', 'Chọn nhiều']);
    expect(defaultDataPresetId('text')).toBe('text');
    expect(defaultDataPresetId('date')).toBe('date');
    expect(defaultDataPresetId('select')).toBe('singleSelect');
    // Đổi Loại không đổi type gốc trong định nghĩa.
    const base = createComponent('date', []);
    const patch = applyDataPreset(
      { ...base, dataPreset: 'dateRange', dateRange: {} }, 'date');
    expect(patch.dateRange).toBeUndefined();
    expect(patch.type).toBeUndefined();
  });
  it('R46 đổi Loại không ghi đè nhãn user đã tự sửa', () => {
    const base = createComponent('text', []);
    // Nhãn mặc định của control gốc -> được điền nhãn gợi ý.
    expect(applyDataPreset(base, 'cccd').label)
      .toMatchObject({ vi: 'Số CCCD' });
    // Nhãn của Loại trước -> đổi Loại khác vẫn điền nhãn mới.
    const cccd = { ...base, dataPreset: 'cccd',
      label: { vi: 'Số CCCD', en: 'National ID number' } };
    expect(applyDataPreset(cccd, 'phone').label)
      .toMatchObject({ vi: 'Số điện thoại' });
    // Nhãn tự sửa -> giữ nguyên, cấu hình khác vẫn áp.
    const custom = { ...base, label: { vi: 'Mã định danh của tôi',
      en: 'My ID' } };
    const patch = applyDataPreset(custom, 'cccd');
    expect(patch.label).toBeUndefined();
    expect(patch.masked?.mask).toBe('0000 0000 0000');
    expect(patch.dataPreset).toBe('cccd');
  });
  it('R46 tìm kiếm palette theo từ đồng nghĩa ra control gốc + Loại', () => {
    expect(searchDataPresets('cccd')[0]?.id).toBe('cccd');
    expect(searchDataPresets('số điện thoại')[0]?.id).toBe('phone');
    expect(searchDataPresets('so dien thoai')[0]?.id).toBe('phone');
    expect(searchDataPresets('email')[0]?.id).toBe('email');
    const money = searchDataPresets('tiền').map((p) => p.id);
    expect(money).toContain('loanAmount');
    expect(money).toContain('currency');
    expect(searchDataPresets('')).toEqual([]);
    expect(searchDataPresets('xyzqq')).toEqual([]);
    // Kết quả tìm kiếm tạo primitive đã đặt Loại, không type specific.
    const found = createPresetComponent(
      searchDataPresets('cccd')[0].id, []);
    expect(found.type).toBe('text');
    expect(found.dataPreset).toBe('cccd');
  });
  it('block Custom là nhóm: instantiate cấp id/biến mới, đủ con', () => {
    const existing: FormComponent[] = [
      { id: 'c1', type: 'text', label: 'x', variable: 'borrowerName' },
    ];
    const root = instantiateBlock(STARTER_BLOCKS[0], existing);
    expect(root.type).toBe('panel');
    expect(root.components).toHaveLength(4);
    const vars = root.components?.map((child) => child.variable);
    expect(vars).not.toContain('borrowerName');
    expect(new Set(root.components?.map((child) => child.id)).size)
      .toBe(4);
    const saved = makeCustomBlock(root, 'Nhóm của tôi');
    expect(saved.name.vi).toBe('Nhóm của tôi');
    expect(saved.root.components).toHaveLength(4);
  });
});


describe('R45 preset validation có hiệu lực runtime', () => {
  it('CCCD sai pattern báo lỗi, đúng 12 số qua', () => {
    const cccd = createPresetComponent('cccd', []);
    expect(validateValue(cccd, '12345', {}, 'vi').length)
      .toBeGreaterThan(0);
    expect(validateValue(cccd, '012345678901', {}, 'vi')).toEqual([]);
    expect(validateValue(cccd, '', {}, 'vi').length).toBeGreaterThan(0);
  });
  it('họ tên người vay bắt buộc + tối thiểu 3 ký tự', () => {
    const name = createPresetComponent('borrowerName', []);
    expect(validateValue(name, '', {}, 'vi').length).toBeGreaterThan(0);
    expect(validateValue(name, 'An', {}, 'vi').length).toBeGreaterThan(0);
    expect(validateValue(name, 'Nguyễn Văn An', {}, 'vi')).toEqual([]);
  });
  it('số tiền vay dưới mức tối thiểu báo lỗi', () => {
    const amount = createPresetComponent('loanAmount', []);
    expect(validateValue(amount, 500000, {}, 'vi').length)
      .toBeGreaterThan(0);
    expect(validateValue(amount, 250000000, {}, 'vi')).toEqual([]);
  });
});


describe('builder: R47 variant ở properties, palette Cơ bản gọn', () => {
  it('ẩn variant select/button/table/chart/panel khỏi palette', () => {
    for (const type of ['lookup', 'tagbox', 'treeSelect',
      'dataObjectSelect', 'serviceModelSelect', 'actionButton',
      'createInstanceButton', 'userEventListenerButton',
      'expressionButton', 'serviceButton', 'queryTable',
      'gridData', 'dataObjectTable', 'serviceModelTable',
      'miniChart', 'sidePanel'] as const) {
      expect(PALETTE_HIDDEN_TYPES).toContain(type);
      // Type cũ vẫn tạo/render được (legacy definition).
      expect(createComponent(type, []).type).toBe(type);
    }
    // Nâng cao thật chuyển khỏi Cơ bản sang Nâng cao.
    for (const type of ['richText', 'chatThread',
      'a11yToolbar'] as const) {
      expect(isAdvancedPaletteType(type)).toBe(true);
      expect(basicPaletteItems('form').map((i) => i.type))
        .not.toContain(type);
    }
    // R49 tile Cơ bản 27/29; R54 gộp textarea -> 26/28.
    expect(basicPaletteItems('form')).toHaveLength(28); // R61 +matrix, R119 +Toolbar
    expect(basicPaletteItems('page')).toHaveLength(30); // R61 +matrix, R119 +Toolbar
  });
  it('áp variant không đổi type gốc, không ghi đè nhãn tự sửa', () => {
    const select = createComponent('select', []);
    const lookupPatch = applyVariantPreset(select, 'selectLookup');
    expect(lookupPatch.type).toBeUndefined();
    expect(lookupPatch.lookup?.serverSearch).toBe(true);
    const lookup = { ...select, ...lookupPatch };
    expect(currentVariantId(lookup)).toBe('selectLookup');
    expect(effectiveComponentType(lookup)).toBe('lookup');
    const custom = { ...lookup, label: { vi: 'Tỉnh của tôi', en: 'My province' } };
    const treePatch = applyVariantPreset(custom, 'selectTree');
    expect(treePatch.label).toBeUndefined();
    expect(treePatch.lookup).toBeUndefined();
    expect(effectiveComponentType({ ...custom, ...treePatch }))
      .toBe('treeSelect');
    const button = createComponent('button', []);
    const create = { ...button,
      ...applyVariantPreset(button, 'buttonCreateInstance') };
    expect(create.type).toBe('button');
    expect(currentVariantId(create)).toBe('buttonCreateInstance');
    const table = createComponent('datatable', []);
    const query = { ...table,
      ...applyVariantPreset(table, 'tableQuery') };
    expect(effectiveComponentType(query)).toBe('queryTable');
    const chart = createComponent('chart', []);
    expect(effectiveComponentType({ ...chart,
      ...applyVariantPreset(chart, 'chartMini') })).toBe('miniChart');
    const panel = createComponent('panel', []);
    expect(effectiveComponentType({ ...panel,
      ...applyVariantPreset(panel, 'panelSide') })).toBe('sidePanel');
    expect(variantPresetsFor('select').map((p) => p.id)).toEqual([
      'selectStatic', 'selectLookup', 'selectDataObject',
      'selectService', 'selectTree', 'selectTags']);
  });
  it('tìm kiếm đồng nghĩa ra control gốc kèm variant đặt sẵn', () => {
    expect(searchVariantPresets('tra cứu')[0]?.id).toBe('selectLookup');
    expect(searchVariantPresets('cây')[0]?.id).toBe('selectTree');
    expect(searchVariantPresets('tạo hồ sơ')[0]?.id)
      .toBe('buttonCreateInstance');
    expect(searchVariantPresets('bảng dữ liệu')[0]?.baseType)
      .toBe('datatable');
    const found = createPresetComponent(
      searchVariantPresets('tra cứu')[0].id, []);
    expect(found.type).toBe('select');
    expect(found.lookup?.minChars).toBe(1);
    expect(found.datasource && 'type' in found.datasource
      ? found.datasource.type : undefined).toBe('static');
  });
});

describe('R48 legacy variant migration', () => {
  it('lookup cũ hiện variant Tra cứu, migrate thành select giữ cấu hình', () => {
    const legacy = {
      id: 'f10', type: 'lookup' as const, variable: 'branchLookup',
      label: { vi: 'Chi nhánh (tra cứu cũ)', en: 'Branch' },
      lookup: { minChars: 2, serverSearch: true },
      datasource: { type: 'static' as const, options: [
        { label: { vi: 'Hà Nội', en: 'Hanoi' }, value: 'ha-noi' }] },
    };
    expect(currentVariantId(legacy)).toBe('selectLookup');
    const patch = migrateLegacyPatch(legacy);
    expect(patch.type).toBe('select');
    // Cấu hình/nhãn cũ giữ nguyên: patch không ghi đè lookup/datasource.
    expect(patch.lookup).toBeUndefined();
    expect(patch.datasource).toBeUndefined();
    expect(patch.label).toBeUndefined();
    const migrated = { ...legacy, ...patch };
    expect(currentVariantId(migrated)).toBe('selectLookup');
  });
  it('variant cũ thiếu cấu hình được điền preset, type gốc không đổi', () => {
    const legacy = { id: 'b1', type: 'createInstanceButton' as const,
      label: { vi: 'Tạo', en: 'Create' } };
    const patch = migrateLegacyPatch(legacy);
    expect(patch.type).toBe('button');
    expect(patch.instanceKind).toBe('process');
    expect(migrateLegacyPatch({
      id: 's1', type: 'select' as const,
      label: { vi: 'Chọn', en: 'Select' } })).toEqual({});
  });
  it('R93 actionButton có actionKey migrate button không gắn script mẫu', () => {
    const legacy = { id: 'b2', type: 'actionButton' as const,
      label: { vi: 'Duyệt', en: 'Approve' },
      actionKey: 'approve_document' } as never;
    const patch = migrateLegacyPatch(legacy);
    expect(patch.type).toBe('button');
    expect(patch.action).toBeUndefined();
    expect(patch.expression).toBeUndefined();
  });
});


describe('R49 control gốc + palette gọn + migrate preset cũ', () => {
  it('rating/dynamicPanel/calculated tạo mặc định lưu được', () => {
    const rating = createComponent('rating', []);
    expect(rating.rating?.max).toBe(5);
    expect(rating.variable).toBe('rating');
    const dynamic = createComponent('dynamicPanel', []);
    expect(dynamic.repeat).toBe(true);
    expect(dynamic.repeatConfig).toEqual({ minRows: 1, maxRows: 5 });
    expect(dynamic.components?.map((c) => c.variable))
      .toEqual(['name', 'quantity']);
    const calculated = createComponent('calculated', []);
    expect(calculated.computed).toBe('amount * qty');
    expect(calculated.readonly).toBe(true);
    expect(JSON.parse(JSON.stringify(calculated)).computed)
      .toBe('amount * qty');
  });
  it('palette Cơ bản 26/28, variant hiển thị/link ẩn thành Kiểu', () => {
    const form = basicPaletteItems('form').map((i) => i.type);
    expect(form).toHaveLength(28); // R61 +matrix, R119 +Toolbar
    expect(basicPaletteItems('page')).toHaveLength(30); // R61 +matrix, R119 +Toolbar
    for (const type of ['rating', 'dynamicPanel', 'calculated', 'commandBar']) {
      expect(form).toContain(type);
    }
    for (const type of ['alert', 'badge', 'progress', 'link',
      'wizard', 'accordion', 'splitter', 'masterDetail', 'cardList',
      'orgChart', 'blankSpace', 'subform']) {
      expect(form).not.toContain(type);
    }
    expect(searchVariantPresets('cảnh báo')[0]?.id).toBe('displayAlert');
    expect(searchVariantPresets('liên kết')[0]?.id).toBe('buttonLink');
    expect(searchVariantPresets('nhóm lặp')[0]?.id).toBe('panelDynamic');
    const display = createComponent('textDisplay', []);
    const alert = { ...display,
      ...applyVariantPreset(display, 'displayAlert') };
    expect(alert.type).toBe('textDisplay');
    expect(effectiveComponentType(alert)).toBe('alert');
  });
  it('preset cũ masked/currency/password/dateRange migrate gốc', () => {
    const masked = { id: 'm1', type: 'masked' as const,
      variable: 'cccd', label: { vi: 'CCCD', en: 'ID' },
      masked: { mask: '0000 0000 0000' } };
    expect(migrateLegacyPatch(masked)).toMatchObject({
      type: 'text', dataPreset: 'cccd' });
    expect(migrateLegacyPatch({ id: 'c1', type: 'currency' as const,
      label: { vi: 'Tiền', en: 'Money' },
      currency: { code: 'VND', decimals: 0 } }))
      .toMatchObject({ type: 'number', dataPreset: 'currency' });
    expect(migrateLegacyPatch({ id: 'p1', type: 'password' as const,
      label: { vi: 'Mật khẩu', en: 'Password' } }))
      .toMatchObject({ type: 'text', secret: true,
        dataPreset: 'password' });
    expect(migrateLegacyPatch({ id: 'd1', type: 'dateRange' as const,
      label: { vi: 'Khoảng', en: 'Range' }, dateRange: {} }))
      .toMatchObject({ type: 'date', dataPreset: 'dateRange' });
    expect(migrateLegacyPatch({ id: 'a1', type: 'alert' as const,
      label: { vi: 'Cảnh báo', en: 'Alert' }, level: 'warning' as const }))
      .toMatchObject({ type: 'textDisplay', displayKind: 'alert' });
  });
});

describe('R53 serializeComponentsForBackend', () => {
  it('rating/dynamicPanel/calculated -> type backend nhận, giữ cấu hình', async () => {
    const { serializeComponentsForBackend } = await import('./schema');
    const out = serializeComponentsForBackend([
      { id: 'r', type: 'rating', variable: 'sat', label: 'Đánh giá',
        rating: { max: 5, showValue: true } },
      { id: 'd', type: 'dynamicPanel', variable: 'items', label: 'Nhóm lặp',
        repeat: true, repeatConfig: { minRows: 1, maxRows: 5 },
        components: [{ id: 'd1', type: 'calculated', variable: 'total',
          label: 'Thành tiền', computed: 'amount * qty' }] },
      { id: 'c', type: 'calculated', variable: 'total2', label: 'Tổng',
        computed: 'amount * qty', readonly: true },
      { id: 't', type: 'text', variable: 'name', label: 'Tên' },
    ]);
    expect(out.map((c) => c.type)).toEqual(
      ['slider', 'subform', 'textDisplay', 'text']);
    expect(out[0].rating?.max).toBe(5);
    expect(out[1].repeat).toBe(true);
    expect(out[1].components?.[0].type).toBe('textDisplay');
    expect(out[2].displayKind).toBe('calculated');
    expect(out[2].computed).toBe('amount * qty');
  });
});

describe('R54 deployConfigIssues chặn thiếu cấu hình', () => {
  it('select Data Object/Service trống bị chặn tiếng Việt, đủ thì qua', () => {
    const bad = deployConfigIssues([
      { id: 'b1', type: 'select', variable: 'a',
        label: { vi: 'Chọn đối tượng', en: 'DO' },
        datasource: { type: 'dataObject', definitionKey: '' } },
      { id: 'b2', type: 'select', variable: 'b',
        label: { vi: 'Chọn dịch vụ', en: 'Svc' },
        datasource: { type: 'serviceRegistry', serviceKey: '',
          operationKey: '' } },
    ] as never);
    expect(bad).toHaveLength(2);
    expect(bad[0].message).toContain('chưa chọn đối tượng dữ liệu');
    expect(bad[1].message).toContain('chưa chọn dịch vụ');
    expect(deployConfigIssues([
      { id: 'g1', type: 'select', variable: 'a',
        label: { vi: 'OK', en: 'OK' },
        datasource: { type: 'dataObject', definitionKey: 'loan' } },
    ] as never)).toEqual([]);
  });
  it('R59 type cũ typed select/table thiếu key trần cũng bị chặn', () => {
    const bad = deployConfigIssues([
      { id: 't1', type: 'dataObjectSelect', variable: 'a',
        label: { vi: 'Đối tượng cũ', en: 'DO' } },
      { id: 't2', type: 'serviceModelSelect', variable: 'b',
        label: { vi: 'Dịch vụ cũ', en: 'Svc' }, serviceKey: 'loan' },
      { id: 't3', type: 'dataObjectTable', variable: 'c',
        label: { vi: 'Bảng đối tượng', en: 'T' } },
      { id: 't4', type: 'select', variable: 'd',
        label: { vi: 'Dở dang', en: 'Half' }, operationKey: 'list' },
      { id: 't5', type: 'select', variable: 'e',
        label: { vi: 'Từ điển', en: 'Dict' },
        datasource: { type: 'dictionary', dictionaryKey: '',
          typeName: '' } },
    ] as never);
    expect(bad).toHaveLength(5);
    expect(bad.map((i) => i.componentId))
      .toEqual(['t1', 't2', 't3', 't4', 't5']);
    expect(deployConfigIssues([
      { id: 'g2', type: 'dataObjectSelect', variable: 'a',
        label: { vi: 'OK', en: 'OK' }, definitionKey: 'loan' },
      { id: 'g3', type: 'serviceModelSelect', variable: 'b',
        label: { vi: 'OK', en: 'OK' }, serviceKey: 'loan',
        operationKey: 'list' },
    ] as never)).toEqual([]);
  });
});

describe('R54 gộp Văn bản/Văn bản dài', () => {
  it('palette Cơ bản không còn tile textarea, tìm văn bản dài ra preset', () => {
    expect(basicPaletteItems('form').some((i) => i.type === 'textarea'))
      .toBe(false);
    expect(basicPaletteItems('form')).toHaveLength(28); // R61 +matrix, R119 +Toolbar
    const found = searchVariantPresets('văn bản dài');
    expect(found.some((p) => p.id === 'textMultiline')).toBe(true);
  });
  it('textarea cũ migrate sang text + nhiều dòng, serialize về textarea', () => {
    const old = { id: 't1', type: 'textarea', variable: 'note',
      label: { vi: 'Ghi chú', en: 'Note' } } as never;
    const patch = migrateLegacyPatch(old);
    expect(patch.type).toBe('text');
    expect(patch.textConfig?.multiline).toBe(true);
    const merged = { ...(old as object), ...patch } as never;
    expect(effectiveComponentType(merged)).toBe('textarea');
    expect(serializeComponentsForBackend([merged])[0].type)
      .toBe('textarea');
  });
});
