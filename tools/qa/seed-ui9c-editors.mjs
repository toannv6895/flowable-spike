// Seed UI9C editors (Form/Page/BPMN) qua API — tái chạy được (idempotent:
// đọc version hiện tại rồi PUT/POST với expectedVersion đó).
// Chạy trên EC2: node seed-ui9c-editors.mjs   (BE=http://127.0.0.1:8080)
// Tenant uigate-design, workspace khoi-van-hanh / app mua-hang (đã có từ
// seed-design; script tự tạo lại nếu thiếu, 409 = đã có).
const BASE = process.env.BE || 'http://127.0.0.1:8080';
const T = process.env.TENANT || 'uigate-design';
const GROUPS = 'access-forms,access-slas,access-events,access-channels,'
  + 'access-hub,access-inspect,access-design,access-modeling-write,'
  + 'approvers,managers,admin';
const H = {
  'X-Tenant': T, 'X-User': 'olivia', 'X-Groups': GROUPS,
  'Content-Type': 'application/json',
};
async function call(method, path, body) {
  const r = await fetch(BASE + path, {
    method, headers: H,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await r.text();
  let json; try { json = JSON.parse(text); } catch { json = text; }
  const ok = r.ok || r.status === 409 || (method === 'GET' && r.status === 404);
  console.log(`${ok ? 'OK ' : 'ERR'} ${r.status} ${method} ${path}`
    + (ok ? '' : ' ' + text.slice(0, 240)));
  if (!ok) process.exitCode = 1;
  return { status: r.status, json };
}
const L = (vi, en) => ({ vi, en: en || vi });

// --- Design shell: workspace/app/model -------------------------------------
await call('POST', '/api/design/workspaces', {
  key: 'khoi-van-hanh',
  name: 'Khối Vận hành & Chuỗi cung ứng toàn quốc — điều phối kho bãi, giao nhận và mua sắm tập trung',
});
await call('POST', '/api/design/apps', {
  key: 'mua-hang',
  name: 'Mua hàng tập trung & quản lý nhà cung cấp (ERP/Odoo/MISA)',
  workspaceKey: 'khoi-van-hanh',
});
for (const [key, name, type] of [
  ['form-mau-mua-sam', 'Đề nghị mua sắm thiết bị & vật tư', 'form'],
  ['page-mau-ton-kho', 'Tổng hợp tồn kho theo kho', 'page'],
  ['bpmn-mau-mua-sam', 'Phê duyệt đề nghị mua sắm', 'bpmn'],
]) {
  await call('POST', '/api/design/models', {
    key, name, type, workspaceKey: 'khoi-van-hanh', appKey: 'mua-hang',
  });
}

// --- Form mẫu: nhiều loại trường, lưới span, bảng con, nút -----------------
const formComponents = [
  { id: 'h1', type: 'heading', span: 12, label: L('Thông tin đề nghị', 'Request details') },
  {
    id: 'title', type: 'text', span: 8, variable: 'title', required: true,
    label: L('Tiêu đề đề nghị', 'Request title'),
    placeholder: L('Ví dụ: Mua 40 màn hình cho chi nhánh Hà Nội', 'e.g. Buy 40 monitors'),
  },
  {
    id: 'priority', type: 'select', span: 4, variable: 'priority', required: true,
    label: L('Mức ưu tiên', 'Priority'),
    datasource: { type: 'static', options: [
      { label: L('Thường', 'Normal'), value: 'normal' },
      { label: L('Khẩn', 'Urgent'), value: 'urgent' },
      { label: L('Rất khẩn', 'Critical'), value: 'critical' },
    ] },
  },
  {
    id: 'amount', type: 'number', span: 4, variable: 'amount', required: true,
    label: L('Tổng tiền dự kiến (VNĐ)', 'Estimated total (VND)'),
    placeholder: L('0', '0'),
  },
  {
    id: 'needDate', type: 'date', span: 4, variable: 'needDate',
    label: L('Ngày cần hàng', 'Needed by'),
  },
  {
    id: 'requester', type: 'userPicker', span: 4, variable: 'requester',
    label: L('Người đề nghị', 'Requester'),
  },
  {
    id: 'channel', type: 'radio', span: 6, variable: 'channel',
    label: L('Kênh mua sắm', 'Purchase channel'),
    datasource: { type: 'static', options: [
      { label: L('Tập trung', 'Centralised'), value: 'central' },
      { label: L('Tại chi nhánh', 'At branch'), value: 'branch' },
    ] },
  },
  {
    id: 'multiDelivery', type: 'switch', span: 6, variable: 'multiDelivery',
    label: L('Giao nhiều đợt', 'Multiple deliveries'),
  },
  {
    id: 'lines', type: 'subform', span: 12, variable: 'lines', repeat: true,
    label: L('Danh sách mặt hàng', 'Item list'),
    components: [
      { id: 'itemName', type: 'text', span: 6, variable: 'itemName', required: true,
        label: L('Tên mặt hàng', 'Item'), placeholder: L('Tên / mã hàng', 'Item name / code') },
      { id: 'qty', type: 'number', span: 3, variable: 'qty', required: true,
        label: L('Số lượng', 'Quantity') },
      { id: 'unitPrice', type: 'number', span: 3, variable: 'unitPrice',
        label: L('Đơn giá (VNĐ)', 'Unit price (VND)') },
    ],
  },
  {
    id: 'reason', type: 'textarea', span: 12, variable: 'reason',
    label: L('Lý do mua sắm', 'Reason'),
    placeholder: L('Nhu cầu, thời hạn, nhà cung cấp đề xuất…', 'Need, deadline, suggested supplier…'),
  },
  {
    id: 'attachment', type: 'file', span: 6, variable: 'attachment',
    label: L('Chứng từ đính kèm', 'Attachments'),
  },
  {
    id: 'commit', type: 'checkbox', span: 6, variable: 'commit',
    label: L('Cam kết đúng quy định mua sắm', 'I confirm procurement policy compliance'),
  },
  {
    id: 'checkBudget', type: 'actionButton', span: 4,
    label: L('Kiểm tra ngân sách', 'Check budget'),
    action: { kind: 'assign', targetVariable: 'budgetChecked', expression: 'true' },
  },
  {
    id: 'budgetState', type: 'badge', span: 8, level: 'info',
    label: L('Ngân sách', 'Budget'), text: L('Chưa kiểm tra', 'Not checked yet'),
  },
];
async function putForm(key, name, description) {
  const cur = await call('GET', `/api/forms/${key}`);
  await call('PUT', `/api/forms/${key}`, {
    key, name: L(name), description: L(description),
    allowedGroups: ['mua-hang', 'ke-toan'], favorite: true,
    expectedVersion: cur.json?.version ?? 0,
    components: formComponents,
    outcomes: [
      { value: 'submit', label: L('Gửi phê duyệt', 'Submit'), primary: true },
      { value: 'draft', label: L('Lưu nháp', 'Save draft') },
    ],
  });
}
await putForm('form-mau-mua-sam', 'Đề nghị mua sắm thiết bị & vật tư',
  'Biểu mẫu đề nghị mua sắm dùng chung cho các chi nhánh.');

// --- Page mẫu: heading/cảnh báo/KPI/bảng/biểu đồ/khung ---------------------
const pageComponents = [
  { id: 'h1', type: 'heading', span: 12, label: L('Tổng hợp tồn kho', 'Inventory summary') },
  {
    id: 'note', type: 'alert', span: 12, level: 'warning',
    label: L('Cảnh báo', 'Alert'),
    text: L('12 mặt hàng dưới mức tồn tối thiểu — cần đặt hàng bổ sung trong tuần này.',
      '12 items below minimum stock.'),
  },
  { id: 'kpiTotal', type: 'kpi', span: 4, label: L('Tổng mặt hàng', 'Total items'),
    aggregate: 'count', pageDatasource: { type: 'static', options: [
      { item: 'Màn hình 24 inch' }, { item: 'Bàn phím cơ' },
      { item: 'Ghế công thái học' }, { item: 'Chuột không dây' },
      { item: 'Cáp HDMI' }, { item: 'Ổ cứng SSD 512GB' },
    ] } },
  { id: 'kpiLow', type: 'kpi', span: 4, label: L('Sắp hết hàng', 'Low stock'),
    aggregate: 'count', pageDatasource: { type: 'static', options: [
      { item: 'Bàn phím cơ' }, { item: 'Cáp HDMI' },
    ] } },
  { id: 'kpiInbound', type: 'kpi', span: 4, label: L('Đang chờ nhập', 'Inbound'),
    aggregate: 'count', pageDatasource: { type: 'static', options: [
      { item: 'Phiếu nhập PN-101' }, { item: 'Phiếu nhập PN-102' },
      { item: 'Phiếu nhập PN-103' },
    ] } },
  {
    id: 'stockTable', type: 'datatable', span: 8,
    label: L('Tồn kho theo kho', 'Stock by warehouse'),
    pageDatasource: { type: 'static', options: [
      { warehouse: 'Kho Hà Nội', item: 'Màn hình 24 inch', qty: 132, status: 'Đủ hàng' },
      { warehouse: 'Kho TP. Hồ Chí Minh', item: 'Bàn phím cơ', qty: 18, status: 'Sắp hết' },
      { warehouse: 'Kho Đà Nẵng', item: 'Ghế công thái học', qty: 64, status: 'Đủ hàng' },
    ] },
    columns: [
      { name: 'warehouse', label: L('Kho', 'Warehouse'), sortable: true },
      { name: 'item', label: L('Mặt hàng', 'Item'), sortable: true },
      { name: 'qty', label: L('Tồn', 'Qty'), sortable: true, cellType: 'number' },
      { name: 'status', label: L('Trạng thái', 'Status'), cellType: 'badge' },
    ],
    exportCsv: true, showTotal: true,
  },
  {
    id: 'stockChart', type: 'chart', span: 4, chartType: 'bar',
    label: L('Tồn theo kho', 'Stock by warehouse'),
    pageDatasource: { type: 'static', options: [
      { warehouse: 'Hà Nội', qty: 132 }, { warehouse: 'TP. HCM', qty: 86 },
      { warehouse: 'Đà Nẵng', qty: 64 },
    ] },
    labelField: 'warehouse', valueField: 'qty',
    data: [
      { label: 'Hà Nội', value: 132 }, { label: 'TP. HCM', value: 86 },
      { label: 'Đà Nẵng', value: 64 },
    ],
  },
  {
    id: 'stocktake', type: 'progress', span: 6, value: 72,
    label: L('Kiểm kê kho Hà Nội', 'Hanoi stocktake'),
  },
  {
    id: 'stockState', type: 'badge', span: 6, level: 'warning',
    label: L('Trạng thái kiểm kê', 'Stocktake state'),
    text: L('Đang kiểm kê', 'In progress'),
  },
  {
    id: 'todoPanel', type: 'panel', span: 12,
    label: L('Cần xử lý', 'Needs attention'),
    components: [
      { id: 'todoText', type: 'label', span: 8,
        label: L('Việc tồn', 'Pending'),
        text: L('Kiểm kê kho Hà Nội chưa chốt; 3 phiếu nhập chờ xác nhận.',
          'Hanoi stocktake open; 3 inbound slips pending.') },
      { id: 'todoBtn', type: 'actionButton', span: 4,
        label: L('Mở danh sách việc', 'Open tasks'),
        action: { kind: 'assign', targetVariable: 'opened', expression: 'true' } },
    ],
  },
];
// Backend validator: static datasource cần options[]; frontend type dùng
// items[] — gửi cả hai (cùng dữ liệu) để hai phía đều đọc được.
for (const c of pageComponents) {
  if (c.pageDatasource?.type === 'static') c.pageDatasource.items = c.pageDatasource.options;
}
async function putPage(key, name, description) {
  const cur = await call('GET', `/api/pages/${key}`);
  await call('PUT', `/api/pages/${key}`, {
    key, name: L(name), description: L(description),
    allowedGroups: ['mua-hang', 'ke-toan'], favorite: true,
    modelType: 'page', schemaVersion: 2,
    expectedVersion: cur.json?.version ?? 0,
    components: pageComponents, outcomes: [],
  });
}
await putPage('page-mau-ton-kho', 'Tổng hợp tồn kho theo kho',
  'Trang tổng hợp tồn kho, cảnh báo sắp hết và việc cần xử lý.');
// Lấp definition cho model page-ugly đã có (trước đây chỉ có model, GET
// /api/pages/page-ugly 404 nên builder hiện key thô trên giấy trắng).
await putPage('page-ugly',
  'Trang tổng hợp tồn kho theo kho / chi nhánh / mặt hàng — cập nhật thời gian thực (1.234.567 dòng)',
  'Trang tổng hợp tồn kho, cảnh báo sắp hết và việc cần xử lý.');

// --- BPMN mẫu: nhiều loại node, nhãn dài, bố cục rắn 2 hàng ----------------
// Hàng 1 trái->phải, hàng 2 phải->trái; node task rộng 170 để nhãn dài
// wrap trọn 3-4 dòng trong node.
const nodes = [
  { id: 'start', type: 'startEvent', label: 'Bắt đầu — tiếp nhận đề nghị mua sắm', x: 40, y: 150, props: { formKey: 'form-mau-mua-sam' } },
  { id: 'check', type: 'userTask', label: 'Thẩm định nhu cầu & đối chiếu ngân sách phòng ban', x: 150, y: 120, w: 170, h: 88, props: { assignee: 'olivia', formKey: 'form-mau-mua-sam' } },
  { id: 'budget', type: 'serviceTask', label: 'Kiểm tra hạn mức ngân sách còn lại trên ERP', x: 390, y: 120, w: 170, h: 88, props: { serviceKey: 'erpBudget', operationKey: 'checkBudget' } },
  { id: 'gwAmount', type: 'exclusiveGateway', label: 'Vượt hạn mức phê duyệt cấp phòng?', x: 620, y: 139, props: {} },
  { id: 'approve', type: 'userTask', label: 'Phê duyệt cấp giám đốc khối vận hành', x: 730, y: 120, w: 170, h: 88, props: { candidateGroups: 'managers' } },
  { id: 'order', type: 'manualTask', label: 'Chuẩn bị & gửi đơn đặt hàng cho nhà cung cấp đã chọn', x: 730, y: 300, w: 170, h: 88, props: {} },
  { id: 'waitGoods', type: 'intermediateTimer', label: 'Chờ giao hàng — hẹn kiểm tra sau 3 ngày', x: 645, y: 326, props: {} },
  { id: 'receive', type: 'userTask', label: 'Nghiệm thu, đối chiếu chứng từ & nhập kho', x: 390, y: 300, w: 170, h: 88, props: { candidateGroups: 'approvers' } },
  { id: 'pay', type: 'manualTask', label: 'Đối chiếu điều kiện thanh toán & hồ sơ chứng từ', x: 150, y: 300, w: 170, h: 88, props: {} },
  { id: 'end', type: 'endEvent', label: 'Kết thúc — hoàn tất mua sắm', x: 40, y: 326, props: {} },
];
const edges = [
  { id: 'e1', source: 'start', target: 'check' },
  { id: 'e2', source: 'check', target: 'budget' },
  { id: 'e3', source: 'budget', target: 'gwAmount' },
  { id: 'e4', source: 'gwAmount', target: 'approve', label: 'Vượt hạn mức' },
  { id: 'e5', source: 'approve', target: 'order' },
  { id: 'e6', source: 'order', target: 'waitGoods' },
  { id: 'e7', source: 'waitGoods', target: 'receive' },
  { id: 'e8', source: 'receive', target: 'pay' },
  { id: 'e9', source: 'pay', target: 'end' },
  { id: 'e10', source: 'gwAmount', target: 'order', label: 'Trong hạn mức' },
];
const xmlType = {
  startEvent: 'startEvent', endEvent: 'endEvent', userTask: 'userTask',
  serviceTask: 'serviceTask', 
  manualTask: 'manualTask', exclusiveGateway: 'exclusiveGateway',
  intermediateTimer: 'intermediateCatchEvent',
};
const esc = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;');
const xmlNodes = nodes.map((n) => {
  const t = xmlType[n.type];
  const extra = n.type === 'intermediateTimer'
    ? '<timerEventDefinition><timeDuration>PT72H</timeDuration></timerEventDefinition>' : '';
  const attrs = n.props.assignee ? ` flowable:assignee="${n.props.assignee}"` : '';
  const ext = [
    n.props.formKey ? `<form:reference key="${n.props.formKey}"/>` : '',
    n.props.serviceKey
      ? `<sr:service key="${n.props.serviceKey}" operation="${n.props.operationKey || ''}"/>` : '',
  ].join('');
  const inner = extra + (ext ? `<extensionElements>${ext}</extensionElements>` : '');
  return inner
    ? `<${t} id="${n.id}" name="${esc(n.label)}"${attrs}>${inner}</${t}>`
    : `<${t} id="${n.id}" name="${esc(n.label)}"${attrs}/>`;
}).join('\n');
const xmlEdges = edges.map((e) =>
  `<sequenceFlow id="${e.id}" sourceRef="${e.source}" targetRef="${e.target}"`
  + (e.label ? ` name="${esc(e.label)}"` : '') + '/>').join('\n');
const xml = `<?xml version="1.0" encoding="UTF-8"?>
<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:flowable="http://flowable.org/bpmn" xmlns:form="http://example.com/form" xmlns:sr="http://orchestrate.example/sr" targetNamespace="http://flowable.org/processdef">
<process id="bpmn-mau-mua-sam" name="Phê duyệt đề nghị mua sắm" isExecutable="true">
${xmlNodes}
${xmlEdges}
</process>
</definitions>`;
const curBpmn = await call('GET', '/api/modeling/definitions/bpmn/bpmn-mau-mua-sam');
await call('POST', '/api/modeling/definitions', {
  type: 'bpmn', key: 'bpmn-mau-mua-sam', name: 'Phê duyệt đề nghị mua sắm',
  expectedVersion: curBpmn.json?.version ?? 0,
  content: { nodes, edges, variables: [
    { name: 'amount', type: 'number', required: true },
    { name: 'priority', type: 'string' },
  ] },
  xml,
});
console.log('SEED_UI9C_DONE');
