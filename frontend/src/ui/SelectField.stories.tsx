import type { Meta, StoryObj } from '@storybook/react-vite';
import { SelectField } from './SelectField';
import { UGLY } from '../stories/storyStates';

const meta = {
  title: 'Primitive/SelectField',
  component: SelectField,
  tags: ['autodocs'],
  args: {
    label: 'Đơn vị phụ trách',
    placeholder: 'Chọn đơn vị',
    options: [
      { value: 'kinh-doanh', label: 'Phòng Kinh doanh' },
      { value: 'ke-toan', label: 'Phòng Kế toán' },
      { value: 'nhan-su', label: 'Phòng Nhân sự' },
    ],
  },
} satisfies Meta<typeof SelectField>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Empty: Story = { args: { options: [] } };
export const One: Story = {
  args: {
    options: [{ value: 'kinh-doanh', label: 'Phòng Kinh doanh' }],
    defaultValue: 'kinh-doanh',
  },
};
export const Many: Story = {
  args: {
    options: Array.from({ length: 30 }, (_, i) => ({
      value: `don-vi-${i + 1}`,
      label: `Đơn vị trực thuộc số ${i + 1}`,
    })),
  },
};
export const ErrorState: Story = {
  args: { required: true, error: 'Đơn vị phụ trách là bắt buộc.' },
};
export const Disabled: Story = {
  args: { disabled: true, defaultValue: 'ke-toan' },
};
export const Ugly: Story = {
  args: {
    label: UGLY.longName,
    options: [{ value: 'dai', label: UGLY.longOption }],
    defaultValue: 'dai',
  },
};
export const English: Story = {
  args: {
    label: 'Responsible unit',
    placeholder: 'Select a unit',
    options: [
      { value: 'sales', label: 'Sales department' },
      { value: 'finance', label: 'Finance department' },
    ],
  },
  globals: { locale: 'en' },
};
export const Keyboard: Story = {
  tags: ['keyboard-check'],
  args: { label: 'Đơn vị phụ trách' },
};
