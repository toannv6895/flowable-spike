import type { Meta, StoryObj } from '@storybook/react-vite';
import { CheckboxField } from './CheckboxField';
import { UGLY } from '../stories/storyStates';

const meta = {
  title: 'Primitive/CheckboxField',
  component: CheckboxField,
  tags: ['autodocs'],
  args: { label: 'Gửi thông báo cho người phụ trách' },
} satisfies Meta<typeof CheckboxField>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Unchecked: Story = {};
export const Checked: Story = { args: { defaultChecked: true } };
export const Indeterminate: Story = { args: { indeterminate: true } };
export const ErrorState: Story = {
  args: {
    label: 'Tôi xác nhận thông tin đã đúng',
    required: true,
    error: 'Cần xác nhận trước khi gửi duyệt.',
  },
};
export const Disabled: Story = {
  args: { disabled: true, defaultChecked: true },
};
export const Ugly: Story = { args: { label: UGLY.longName } };
export const English: Story = {
  args: { label: 'Notify the responsible person' },
  globals: { locale: 'en' },
};
export const Many: Story = {
  render: () => (
    <div style={{ display: 'grid', gap: 8 }}>
      <CheckboxField label="Gửi thông báo" defaultChecked />
      <CheckboxField label="Đính kèm chứng từ gốc" />
      <CheckboxField label="Ưu tiên xử lý" />
      <CheckboxField label="Đã đóng" disabled />
    </div>
  ),
};
export const Keyboard: Story = {
  tags: ['keyboard-check'],
  args: { label: 'Gửi thông báo cho người phụ trách' },
};
