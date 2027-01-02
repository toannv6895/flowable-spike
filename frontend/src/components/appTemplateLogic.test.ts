import { describe, expect, it } from 'vitest';
import {
  APP_TEMPLATES, templateFormDefinition, templateKeys,
  templatePageDefinition, templateRecordTypeDefinition,
  templateReportDefinition, templateShell,
  type AppTemplateKind,
} from './appTemplateLogic';
import {
  flattenNav, shellTemplatePresetOf,
} from './workspaceapp/shellLogic';

describe('R108 app templates (blank/loan/crm/ticket)', () => {
  const kinds: AppTemplateKind[] = ['blank', 'loan', 'crm', 'ticket'];
  it.each(kinds)('%s: Page has openForm + exportReport actions', (kind) => {
    const spec = APP_TEMPLATES[kind];
    const keys = templateKeys('app1');
    const page = templatePageDefinition(
      spec, keys.pageKey, keys.formKey, keys.reportKey, 'App') as
      unknown as { components: { actions?: Record<string, unknown>[] }[] };
    const actions: Record<string, unknown>[] = [];
    for (const c of page.components) {
      if (c.actions) actions.push(...c.actions);
    }
    expect(actions.map((a) => a.kind)).toEqual(
      ['openForm', 'exportReport', 'exportReport']);
    expect(actions[0]).toMatchObject({
      formKey: 'app1Form', presentation: spec.presentation });
    expect(actions[1]).toMatchObject(
      { reportKey: 'app1Report', exportFormat: 'PDF' });
    expect(actions[2]).toMatchObject({ exportFormat: 'XLSX' });
    // Context filter truyền sang form/report.
    expect((actions[0].parameters as Record<string, string>).recordId).toBe('{{recordId}}');
    const form = templateFormDefinition(
      spec, keys.formKey, 'App', keys.reportKey);
    // heading + fields + nút in báo cáo bản ghi (R112).
    expect(form.components.length).toBe(spec.fields.length + 2);
    const printBtn = form.components.find(
      (c) => c.id === 'printReportBtn') as unknown as {
        actions: { kind: string; reportKey: string;
          parameters: Record<string, string> }[] };
    expect(printBtn.actions[0]).toMatchObject({
      kind: 'exportReport', reportKey: 'app1Report',
      parameters: { recordId: '{{recordId}}' } });
    const report = templateReportDefinition(
      spec, keys.reportKey, 'App', keys.recordTypeKey);
    expect(report.dataset.fields.length).toBeGreaterThanOrEqual(3);
    expect(report.dataset.sourceKey).toBe('app1Record');
  });
  it('presets: loan appWork, crm/blank appOnly, ticket workPortal', () => {
    expect(APP_TEMPLATES.loan.preset).toBe('appWork');
    expect(APP_TEMPLATES.crm.preset).toBe('appOnly');
    expect(APP_TEMPLATES.blank.preset).toBe('appOnly');
    expect(APP_TEMPLATES.ticket.preset).toBe('workPortal');
    for (const kind of kinds) {
      const spec = APP_TEMPLATES[kind];
      const shell = templateShell(spec, 'App', 'app1Home');
      expect(shellTemplatePresetOf(shell)).toBe(spec.preset);
      // Menu app chỉ Page; không Form/Report ngang menu.
      const kindsInMenu = flattenNav(shell.navigation)
        .map((f) => f.node.targetKind).filter(Boolean);
      expect(kindsInMenu).not.toContain('form');
      expect(kindsInMenu).not.toContain('report');
      expect(kindsInMenu).toContain('page');
      // Appbar: logo/title/search/bell/user.
      expect(shell.header.map((i) => i.type)).toEqual(
        ['logo', 'title', 'spacer', 'search', 'iconButton', 'user']);
    }
    const ticket = templateShell(APP_TEMPLATES.ticket, 'App', 'app1Home');
    expect(ticket.navigation[0].children.map((c) => c.targetKind))
      .toEqual(['caseList', 'taskList']);
  });
  it('domain fields differ per template', () => {
    const vars = (kind: AppTemplateKind) =>
      APP_TEMPLATES[kind].fields.map((f) => f.variable);
    expect(vars('loan')).toContain('amount');
    expect(vars('crm')).toContain('phone');
    expect(vars('ticket')).toContain('priority');
    expect(vars('blank')).toHaveLength(3);
  });
});

describe('R112 template record CRUD binding', () => {
  it('page seeds recordBinding list table + record type fields', () => {
    const spec = APP_TEMPLATES.crm;
    const keys = templateKeys('ducDungApp');
    expect(keys.recordTypeKey).toBe('ducDungAppRecord');
    const page = templatePageDefinition(spec, keys.pageKey,
      keys.formKey, keys.reportKey, 'Đức Dũng',
      keys.recordTypeKey) as unknown as {
        components: { id: string; type: string;
          recordBinding?: { view: string; typeKey: string;
            columns: { name: string }[]; searchFields: string[];
            selectionVariable: string } }[] };
    const table = page.components.find((c) => c.id === 'recordsTable');
    expect(table?.type).toBe('datatable');
    expect(table?.recordBinding).toMatchObject({
      view: 'list', typeKey: 'ducDungAppRecord',
      selectionVariable: 'selectedRecordId' });
    expect(table?.recordBinding?.columns.map((c) => c.name))
      .toEqual(spec.fields.map((f) => f.variable));
    expect(table?.recordBinding?.searchFields).toContain('phone');
    const def = templateRecordTypeDefinition(
      spec, keys.recordTypeKey, 'Đức Dũng');
    expect(def.typeKey).toBe('ducDungAppRecord');
    expect(def.fields.map((f) => f.name))
      .toEqual(spec.fields.map((f) => f.variable));
    expect(def.fields[0]).toMatchObject(
      { required: true, unique: true, indexed: true });
    expect(def.initialStatus).toBe('active');
    // Không có recordTypeKey (app cũ) thì không seed bảng chết.
    const legacy = templatePageDefinition(spec, keys.pageKey,
      keys.formKey, keys.reportKey, 'Đức Dũng') as unknown as {
        components: { id: string }[] };
    expect(legacy.components.some((c) => c.id === 'recordsTable'))
      .toBe(false);
  });
});

describe('R116 invoice list/form + lookup grid', () => {
  it('list page, detail form, multi-column lookup, save/cancel', async () => {
    const { templateRecordTypeDefinitions } = await import('./appTemplateLogic');
    const spec = APP_TEMPLATES.invoice;
    const keys = templateKeys('ducDungApp');
    const page = templatePageDefinition(spec, keys.pageKey, keys.formKey,
      keys.reportKey, 'Đức Dũng', keys.recordTypeKey) as unknown as {
        components: Record<string, any>[] };
    const byId = Object.fromEntries(page.components.map((c) => [c.id, c]));
    expect(byId.invoicesTable.recordBinding.typeKey)
      .toBe('ducDungAppRecord');
    // R119: Toolbar root thay 3 nút hardcode, search phải nối grid.
    const toolbarItems = Object.fromEntries(
      byId.invoiceToolbar.commandBar.items.map((i: any) => [i.id, i]));
    expect(byId.invoiceToolbar.type).toBe('commandBar');
    expect(byId.invoiceToolbar.commandBar).toMatchObject({
      variant: 'toolbar', panel: true, position: 'sticky-top',
      searchVariable: 'invoiceSearch' });
    // R120: Reload ở Toolbar pin row, action reload grid master.
    expect(toolbarItems.reloadInvoices).toMatchObject(
      { icon: 'refresh' });
    expect(toolbarItems.reloadInvoices.actions[0]).toEqual(
      { kind: 'reload', targetComponentId: 'invoicesTable' });
    expect(toolbarItems.newInvoice.actions[0]).toMatchObject(
      { kind: 'openForm', formKey: keys.formKey });
    expect(toolbarItems.editInvoice.actions[0].kind).toBe('openForm');
    expect(toolbarItems.exportInvoice).toMatchObject({ icon: 'print' });
    expect(toolbarItems.invoiceSearch.kind).toBe('search');
    expect(byId.invoicesTable.recordBinding.searchVariable)
      .toBe('invoiceSearch');
    expect(byId.invoiceLinesTable.recordBinding.hideSearch).toBe(true);
    expect(byId.invoiceLinesTable.recordBinding).toMatchObject({
      typeKey: 'ducDungAppInvoiceLine',
      filter: { field: 'invoiceId', valueVariable: 'selectedRecordId' } });
    const form = templateFormDefinition(spec, keys.formKey, 'Đức Dũng',
      keys.reportKey) as unknown as {
        components: Record<string, any>[];
        outcomes: Record<string, any>[] };
    const fById = Object.fromEntries(
      form.components.map((c) => [c.id, c]));
    // R120 XAF: master khách hàng trên (ảnh + ngày mặc định hôm
    // nay + group thông tin thêm thu gọn), detail dưới nhiều tab
    // icon — không còn 2 tab khách hàng/dòng hàng tách master.
    expect(form.components.map((c) => c.id)).toEqual([
      'invoiceFormToolbar', 'customerHeading', 'customerImage',
      'invoiceDate', 'customerCode', 'customerName', 'phone',
      'address', 'customerExtra', 'invoiceDetailTabs']);
    expect(fById.customerImage).toMatchObject(
      { type: 'file', accept: 'image/*' });
    expect(fById.invoiceDate).toMatchObject(
      { type: 'date', defaultToday: true });
    expect(fById.customerExtra.type).toBe('accordion');
    expect(fById.customerExtra.sections[0].components.map(
      (c: any) => c.id)).toEqual(
      ['customerEmail', 'customerTaxCode', 'customerNote']);
    const detailTabs = fById.invoiceDetailTabs.tabs;
    expect(detailTabs.map((t: any) => [t.key, t.icon])).toEqual([
      ['lines', 'grid'], ['payment', 'card'], ['note', 'note'],
      ['attachments', 'paperclip']]);
    expect(detailTabs[0].components.map((c: any) => c.id))
      .toEqual(['lines', 'totalAmount']);
    expect(fById.invoiceFormToolbar.type).toBe('commandBar');
    expect(fById.invoiceFormToolbar.commandBar).toMatchObject({
      variant: 'toolbar', panel: true, position: 'sticky-top' });
    const formItems = Object.fromEntries(
      fById.invoiceFormToolbar.commandBar.items.map(
        (i: any) => [i.id, i]));
    expect(Object.keys(formItems)).toEqual([
      'xafNewBtn', 'xafDeleteBtn', 'xafSaveNewBtn',
      'newCustomerBtn', 'exportInvoiceBtn']);
    expect(formItems.xafSaveNewBtn.actions[0]).toMatchObject(
      { kind: 'submit', outcomeValue: 'saveAndNew' });
    expect(formItems.newCustomerBtn.actions[0].formKey)
      .toBe(keys.customerFormKey);
    expect(detailTabs[0].components[1]).toMatchObject({ span: 3, offset: 9 });
    expect(fById.customerCode.datasource.displayColumns).toHaveLength(4);
    const linesComp = detailTabs[0].components[0];
    expect(fById.customerCode.datasource.fill).toEqual(
      { customerName: 'customerName', phone: 'phone', address: 'address' });
    expect(linesComp.grid.keyboard).toEqual(
      { enterNext: true, tabNext: true, autoAddRow: true });
    const product = linesComp.components[0];
    expect(product.datasource.displayColumns).toHaveLength(4);
    expect(product.datasource.fill).toEqual(
      { productName: 'productName', unit: 'unit', price: 'price' });
    expect(form.outcomes.map((o) => o.value)).toEqual(
      ['cancel', 'delete', 'saveAndNew', 'submit']);
    expect(templateRecordTypeDefinitions(spec, 'ducDungApp', 'Đức Dũng')
      .map((d) => d.typeKey)).toEqual(
      ['ducDungAppCustomer', 'ducDungAppProduct', 'ducDungAppRecord',
      'ducDungAppInvoiceLine']);
  });
});
