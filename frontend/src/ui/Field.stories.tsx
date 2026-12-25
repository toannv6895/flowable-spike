import type { Meta, StoryObj } from '@storybook/react-vite';
import { expect, userEvent, within } from 'storybook/test';
import { Field } from './Field';
import { UGLY } from '../stories/storyStates';

/**
 * FieldWrapper hiện hành (src/ui/Field.tsx): một chủ sở hữu duy nhất
 * của label/hint/error, nối bằng htmlFor + aria-describedby +
 * aria-invalid. Lát fieldwrapper mở rộng contract này; story ở đây
 * khóa hành vi hiện tại mọi state để thay đổi lặng bị bắt.
 */
const meta = {
  title: 'Primitive/Field',
  component: Field,
  tags: ['autodocs'],
  args: { label: 'Tên hồ sơ', children: <input defaultValue="" /> },
} satisfies Meta<typeof Field>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Empty: Story = {};
export const OneValue: Story = {
  args: { children: <input defaultValue="Hồ sơ mua sắm quý I" /> },
};
export const Required: Story = { args: { required: true } };
export const Hint: Story = {
  args: { hint: 'Nhập đúng tên trên chứng từ gốc.' },
};
export const ErrorState: Story = {
  args: {
    required: true,
    hint: 'Nhập đúng tên trên chứng từ gốc.',
    error: 'Tên hồ sơ là bắt buộc.',
  },
};
export const Readonly: Story = {
  args: {
    label: 'Mã hồ sơ',
    children: <input defaultValue="HS-2026-0001" readOnly />,
  },
};
export const Disabled: Story = {
  args: { children: <input defaultValue="Hồ sơ đã đóng" disabled /> },
};
export const Ugly: Story = {
  args: {
    label: UGLY.longName,
    hint: `Số tiền ${UGLY.bigNumber} đồng, hạn ${UGLY.edgeDate}.`,
    children: <input defaultValue={UGLY.longName} />,
  },
};
export const English: Story = {
  args: {
    label: 'Record name',
    hint: 'Use the exact name on the source document.',
    error: 'Record name is required.',
    required: true,
  },
  globals: { locale: 'en' },
};
export const ManyFields: Story = {
  render: () => (
    <div style={{ display: 'grid', gap: 16, maxWidth: 560 }}>
      <Field label="Tên hồ sơ" required>
        <input defaultValue="Hồ sơ mua sắm quý I" />
      </Field>
      <Field label="Đơn vị" hint="Đơn vị phụ trách xử lý.">
        <input defaultValue="Phòng Kinh doanh" />
      </Field>
      <Field label="Hạn xử lý" error="Hạn xử lý đã qua.">
        <input defaultValue={UGLY.edgeDate} />
      </Field>
    </div>
  ),
};
export const Keyboard: Story = {
  tags: ['keyboard-check'],
  args: { label: 'Tên hồ sơ', required: true },
  play: async ({ canvasElement }) => {
    const canvas = within(canvasElement);
    await userEvent.tab();
    expect(canvas.getByLabelText(/Tên hồ sơ/)).toHaveFocus();
  },
};
