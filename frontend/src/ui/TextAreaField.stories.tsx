import type { Meta, StoryObj } from '@storybook/react-vite';
import { TextAreaField } from './TextAreaField';
import { UGLY } from '../stories/storyStates';

const meta = {
  title: 'Primitive/TextAreaField',
  component: TextAreaField,
  tags: ['autodocs'],
  args: { label: 'Mô tả', placeholder: 'Nhập mô tả hồ sơ', rows: 4 },
} satisfies Meta<typeof TextAreaField>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Empty: Story = {};
export const OneValue: Story = {
  args: { defaultValue: 'Hồ sơ mua sắm thiết bị văn phòng quý I.' },
};
export const ErrorState: Story = {
  args: { required: true, error: 'Mô tả là bắt buộc.' },
};
export const Readonly: Story = {
  args: { defaultValue: 'Nội dung đã phê duyệt.', readOnly: true },
};
export const Disabled: Story = {
  args: { defaultValue: 'Hồ sơ đã đóng.', disabled: true },
};
export const Ugly: Story = {
  args: {
    label: UGLY.longName,
    defaultValue: `${UGLY.longName}\nSố tiền ${UGLY.bigNumber} đồng.`,
  },
};
export const English: Story = {
  args: { label: 'Description', placeholder: 'Enter a description' },
  globals: { locale: 'en' },
};
export const Keyboard: Story = {
  tags: ['keyboard-check'],
  args: { label: 'Mô tả' },
};
