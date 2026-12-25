import type { Meta, StoryObj } from '@storybook/react-vite';
import type { Identity } from '../api/types';
import type {
  ComponentType, FormComponent, FormSchema, Locale,
} from '../formspike/schema';
import { UGLY } from '../stories/storyStates';
import { AntdFormView } from './AntdFormView';

/**
 * Element đại diện mỗi kind (field/item/container/display/action)
 * render qua đúng đường runtime AntdFormView với schema fixture giả,
 * không gọi API. Phủ sóng đo ở src/stories/coverage.ts (x/97);
 * phủ đủ 97 element là đợt nối tiếp, không tuyên bố trong đợt này.
 * Overlay (modal) bắt đầu đóng, mở bằng nút trigger như bài học
 * Sailwind; cổng axe bấm trigger qua tag `overlay-open`.
 */
const identity: Identity = {
  tenant: 'story',
  user: 'story-user',
  groups: 'viewer',
};

let seq = 0;
function comp(
  type: ComponentType,
  partial: Partial<FormComponent> = {},
): FormComponent {
  seq += 1;
  return {
    id: `story-${type}-${seq}`,
    type,
    label: { vi: type, en: type },
    ...partial,
  };
}

function schema(components: FormComponent[]): FormSchema {
  return {
    key: 'story-fixture',
    name: { vi: 'Biểu mẫu mẫu', en: 'Sample form' },
    components,
    outcomes: [
      { value: 'submit', label: { vi: 'Gửi duyệt', en: 'Submit' }, primary: true },
      { value: 'cancel', label: { vi: 'Huỷ', en: 'Cancel' }, ignoreValidation: true },
    ],
  };
}

function render(
  components: FormComponent[],
  locale: Locale = 'vi',
  initialData?: Record<string, unknown>,
) {
  return (
    <AntdFormView
      identity={identity}
      schema={schema(components)}
      locale={locale}
      initialData={initialData}
    />
  );
}

const unitOptions = {
  type: 'static' as const,
  options: [
    { label: { vi: 'Phòng Kinh doanh', en: 'Sales department' }, value: 'kinh-doanh' },
    { label: { vi: 'Phòng Kế toán', en: 'Finance department' }, value: 'ke-toan' },
    { label: { vi: 'Phòng Nhân sự', en: 'Human resources' }, value: 'nhan-su' },
  ],
};

const meta = {
  title: 'Element/States',
  tags: ['autodocs'],
} satisfies Meta;

export default meta;
type Story = StoryObj<typeof meta>;

export const FieldEmpty: Story = {
  render: () => render([
    comp('text', {
      label: { vi: 'Tên hồ sơ', en: 'Record name' },
      variable: 'name',
      required: true,
      placeholder: { vi: 'Nhập tên hồ sơ', en: 'Enter record name' },
    }),
    comp('number', {
      label: { vi: 'Số tiền (đồng)', en: 'Amount (VND)' },
      variable: 'amount',
    }),
    comp('date', {
      label: { vi: 'Hạn xử lý', en: 'Due date' },
      variable: 'dueDate',
    }),
    comp('textarea', {
      label: { vi: 'Mô tả', en: 'Description' },
      variable: 'description',
    }),
  ]),
};

export const FieldOneAndMany: Story = {
  render: () => render([
    comp('select', {
      label: { vi: 'Đơn vị phụ trách', en: 'Responsible unit' },
      variable: 'unit',
      datasource: unitOptions,
    }),
    comp('radio', {
      label: { vi: 'Mức ưu tiên', en: 'Priority' },
      variable: 'priority',
      datasource: {
        type: 'static',
        options: [
          { label: { vi: 'Thường', en: 'Normal' }, value: 'normal' },
          { label: { vi: 'Cao', en: 'High' }, value: 'high' },
          { label: { vi: 'Khẩn', en: 'Urgent' }, value: 'urgent' },
        ],
      },
    }),
    comp('checkboxGroup', {
      label: { vi: 'Kênh thông báo', en: 'Notification channels' },
      variable: 'channels',
      datasource: {
        type: 'static',
        options: [
          { label: { vi: 'Thư điện tử', en: 'Email' }, value: 'email' },
          { label: { vi: 'Tin nhắn nội bộ', en: 'Internal message' }, value: 'chat' },
          { label: { vi: 'Bảng tin đơn vị', en: 'Unit board' }, value: 'board' },
        ],
      },
    }),
    comp('switch', {
      label: { vi: 'Ưu tiên xử lý', en: 'Prioritise' },
      variable: 'prioritised',
    }),
  ], 'vi', { unit: 'kinh-doanh', priority: 'high', channels: ['email'] }),
};

export const FieldUgly: Story = {
  render: () => render([
    comp('text', {
      label: { vi: UGLY.longName, en: UGLY.longName },
      variable: 'name',
      description: {
        vi: `Số tiền ${UGLY.bigNumber} đồng, hạn ${UGLY.edgeDate}.`,
        en: `Amount ${UGLY.bigNumber} VND, due ${UGLY.edgeDate}.`,
      },
    }),
    comp('select', {
      label: { vi: 'Đơn vị phụ trách', en: 'Responsible unit' },
      variable: 'unit',
      datasource: {
        type: 'static',
        options: [{ label: { vi: UGLY.longOption, en: UGLY.longOption }, value: 'dai' }],
      },
    }),
  ], 'vi', { name: UGLY.longName, unit: 'dai' }),
};

export const FieldReadonlyDisabled: Story = {
  render: () => render([
    comp('text', {
      label: { vi: 'Mã hồ sơ', en: 'Record code' },
      variable: 'code',
      readonly: true,
    }),
    comp('text', {
      label: { vi: 'Trạng thái', en: 'Status' },
      variable: 'status',
      disabled: true,
    }),
    comp('select', {
      label: { vi: 'Đơn vị phụ trách', en: 'Responsible unit' },
      variable: 'unit',
      disabled: true,
      datasource: unitOptions,
    }),
  ], 'vi', { code: 'HS-2026-0001', status: 'Đã đóng', unit: 'ke-toan' }),
};

/** Không quyền: element khai permissionGroups ngoài nhóm của user
 * phải ẩn hẳn khỏi giao diện (server vẫn là cổng cuối 403/404). */
export const NoPermission: Story = {
  render: () => render([
    comp('heading', {
      label: { vi: 'Thông tin hồ sơ', en: 'Record information' },
      text: { vi: 'Thông tin hồ sơ', en: 'Record information' },
    }),
    comp('text', {
      label: { vi: 'Tên hồ sơ', en: 'Record name' },
      variable: 'name',
    }),
    comp('number', {
      label: { vi: 'Lương (chỉ nhân sự)', en: 'Salary (HR only)' },
      variable: 'salary',
      permissionGroups: ['hr-admin'],
    }),
    comp('button', {
      label: { vi: 'Phê duyệt cấp cao', en: 'Senior approval' },
      permissionGroups: ['hr-admin'],
    }),
  ], 'vi', { name: 'Hồ sơ mua sắm quý I' }),
};

export const DisplayStates: Story = {
  render: () => render([
    comp('heading', {
      label: { vi: 'Tiến độ xử lý', en: 'Processing progress' },
      text: { vi: 'Tiến độ xử lý', en: 'Processing progress' },
    }),
    comp('alert', {
      label: { vi: 'Cảnh báo', en: 'Warning' },
      text: {
        vi: 'Hồ sơ sắp đến hạn xử lý, cần bổ sung chứng từ gốc.',
        en: 'This record is near its deadline; original documents are missing.',
      },
      level: 'warning',
    }),
    comp('badge', {
      label: { vi: 'Trạng thái', en: 'Status' },
      text: { vi: 'Chờ duyệt', en: 'Pending approval' },
      level: 'info',
    }),
    comp('progress', {
      label: { vi: 'Hoàn thành', en: 'Completion' },
      value: 65,
    }),
    comp('divider', { label: { vi: '', en: '' } }),
    comp('list', {
      label: { vi: 'Chứng từ đính kèm', en: 'Attached documents' },
      items: [
        { vi: 'Tờ trình mua sắm.pdf', en: 'Purchase request.pdf' },
        { vi: 'Báo giá nhà cung cấp.pdf', en: 'Supplier quotation.pdf' },
        { vi: 'Biên bản nghiệm thu.pdf', en: 'Acceptance minutes.pdf' },
      ],
    }),
  ]),
};

export const DisplayEmptyAndOne: Story = {
  render: () => render([
    comp('list', {
      label: { vi: 'Chứng từ đính kèm', en: 'Attached documents' },
      items: [],
    }),
    comp('list', {
      label: { vi: 'Người liên quan', en: 'Related people' },
      items: [{ vi: 'Nguyễn Văn Toàn', en: 'Nguyen Van Toan' }],
    }),
    comp('progress', {
      label: { vi: 'Hoàn thành', en: 'Completion' },
      value: 0,
    }),
  ]),
};

export const ContainerPanelTabs: Story = {
  render: () => render([
    comp('panel', {
      label: { vi: 'Thông tin chung', en: 'General information' },
      components: [
        comp('text', {
          label: { vi: 'Tên hồ sơ', en: 'Record name' },
          variable: 'name',
          required: true,
        }),
        comp('select', {
          label: { vi: 'Đơn vị phụ trách', en: 'Responsible unit' },
          variable: 'unit',
          datasource: unitOptions,
        }),
      ],
    }),
    comp('tabs', {
      label: { vi: 'Chi tiết', en: 'Details' },
      tabs: [
        {
          key: 'overview',
          label: { vi: 'Tổng quan', en: 'Overview' },
          components: [
            comp('textarea', {
              label: { vi: 'Mô tả', en: 'Description' },
              variable: 'description',
            }),
          ],
        },
        {
          key: 'history',
          label: { vi: 'Lịch sử', en: 'History' },
          components: [
            comp('list', {
              label: { vi: 'Sự kiện', en: 'Events' },
              items: [
                { vi: 'Tạo hồ sơ', en: 'Record created' },
                { vi: 'Gửi duyệt', en: 'Submitted for approval' },
              ],
            }),
          ],
        },
      ],
    }),
  ], 'vi', { name: 'Hồ sơ mua sắm quý I', unit: 'kinh-doanh' }),
};

/** Overlay bắt đầu đóng; cổng axe bấm trigger rồi mới đo hộp thoại. */
export const ModalClosedTrigger: Story = {
  tags: ['overlay-open'],
  render: () => render([
    comp('text', {
      label: { vi: 'Tên hồ sơ', en: 'Record name' },
      variable: 'name',
    }),
    comp('modal', {
      label: { vi: 'Bổ sung chứng từ', en: 'Add documents' },
      triggerLabel: { vi: 'Mở bổ sung chứng từ', en: 'Open add documents' },
      components: [
        comp('textarea', {
          label: { vi: 'Ghi chú bổ sung', en: 'Additional note' },
          variable: 'note',
        }),
      ],
    }),
  ], 'vi', { name: 'Hồ sơ mua sắm quý I' }),
};

export const ActionStates: Story = {
  render: () => render([
    comp('button', {
      label: { vi: 'Gửi duyệt', en: 'Submit for approval' },
      variant: 'primary',
    }),
    comp('button', {
      label: { vi: 'Lưu nháp', en: 'Save draft' },
      variant: 'default',
    }),
    comp('button', {
      label: { vi: 'Xoá hồ sơ', en: 'Delete record' },
      variant: 'danger',
      disabled: true,
    }),
  ]),
};

export const English: Story = {
  globals: { locale: 'en' },
  render: () => render([
    comp('heading', {
      label: { vi: 'Thông tin hồ sơ', en: 'Record information' },
      text: { vi: 'Thông tin hồ sơ', en: 'Record information' },
    }),
    comp('text', {
      label: { vi: 'Tên hồ sơ', en: 'Record name' },
      variable: 'name',
      required: true,
    }),
    comp('select', {
      label: { vi: 'Đơn vị phụ trách', en: 'Responsible unit' },
      variable: 'unit',
      datasource: unitOptions,
    }),
    comp('alert', {
      label: { vi: 'Cảnh báo', en: 'Warning' },
      text: {
        vi: 'Hồ sơ sắp đến hạn xử lý.',
        en: 'This record is near its deadline.',
      },
      level: 'warning',
    }),
  ], 'en', { name: 'Q1 purchasing record', unit: 'sales' }),
};

export const Keyboard: Story = {
  tags: ['keyboard-check'],
  render: () => render([
    comp('text', {
      label: { vi: 'Tên hồ sơ', en: 'Record name' },
      variable: 'name',
      required: true,
    }),
    comp('select', {
      label: { vi: 'Đơn vị phụ trách', en: 'Responsible unit' },
      variable: 'unit',
      datasource: unitOptions,
    }),
    comp('switch', {
      label: { vi: 'Ưu tiên xử lý', en: 'Prioritise' },
      variable: 'prioritised',
    }),
  ]),
};
