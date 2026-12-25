import type { Meta, StoryObj } from '@storybook/react-vite';
import { TextField } from './TextField';
import { UGLY } from '../stories/storyStates';

const meta = {
  title: 'Primitive/TextField',
  component: TextField,
  tags: ['autodocs'],
  args: { label: 'Tên hồ sơ', placeholder: 'Nhập tên hồ sơ' },
} satisfies Meta<typeof TextField>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Empty: Story = {};
export const OneValue: Story = {
  args: { defaultValue: 'Hồ sơ mua sắm quý I' },
};
export const RequiredError: Story = {
  args: { required: true, error: 'Tên hồ sơ là bắt buộc.' },
};
export const Hint: Story = {
  args: { hint: 'Nhập đúng tên trên chứng từ gốc.' },
};
export const Readonly: Story = {
  args: { label: 'Mã hồ sơ', defaultValue: 'HS-2026-0001', readOnly: true },
};
export const Disabled: Story = {
  args: { defaultValue: 'Hồ sơ đã đóng', disabled: true },
};
export const Ugly: Story = {
  args: {
    label: UGLY.longName,
    defaultValue: `${UGLY.bigNumber} đồng — hạn ${UGLY.edgeDate}`,
  },
};
export const English: Story = {
  args: {
    label: 'Record name',
    placeholder: 'Enter record name',
    error: 'Record name is required.',
    required: true,
  },
  globals: { locale: 'en' },
};
export const Keyboard: Story = {
  tags: ['keyboard-check'],
  args: { label: 'Tên hồ sơ' },
};
