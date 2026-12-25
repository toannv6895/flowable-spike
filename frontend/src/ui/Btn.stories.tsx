import type { Meta, StoryObj } from '@storybook/react-vite';
import { expect, userEvent, within } from 'storybook/test';
import { Btn } from './Btn';
import { UGLY } from '../stories/storyStates';

const meta = {
  title: 'Primitive/Btn',
  component: Btn,
  tags: ['autodocs'],
  args: { children: 'Lưu hồ sơ' },
} satisfies Meta<typeof Btn>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Primary: Story = { args: { variant: 'primary' } };
export const Secondary: Story = {};
export const Danger: Story = {
  args: { variant: 'danger', children: 'Xoá hồ sơ' },
};
export const Ghost: Story = { args: { variant: 'ghost', children: 'Huỷ' } };
export const Loading: Story = {
  args: { variant: 'primary', loading: true, children: 'Đang lưu' },
};
export const Disabled: Story = { args: { disabled: true } };
export const UglyLongLabel: Story = {
  args: { variant: 'primary', children: UGLY.longName },
};
export const English: Story = {
  args: { variant: 'primary', children: 'Save record' },
  globals: { locale: 'en' },
};
/** Một primary mỗi vùng; secondary text-only (constitution icon). */
export const ManyActions: Story = {
  render: () => (
    <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
      <Btn variant="primary">Lưu hồ sơ</Btn>
      <Btn>Gửi duyệt</Btn>
      <Btn variant="ghost">Huỷ</Btn>
      <Btn variant="danger" dataPrimary={false}>Xoá</Btn>
    </div>
  ),
};
export const Keyboard: Story = {
  tags: ['keyboard-check'],
  render: () => (
    <div style={{ display: 'flex', gap: 8 }}>
      <Btn variant="primary">Lưu hồ sơ</Btn>
      <Btn>Huỷ</Btn>
    </div>
  ),
  play: async ({ canvasElement }) => {
    const canvas = within(canvasElement);
    await userEvent.tab();
    expect(canvas.getByRole('button', { name: 'Lưu hồ sơ' }))
      .toHaveFocus();
    await userEvent.tab();
    expect(canvas.getByRole('button', { name: 'Huỷ' })).toHaveFocus();
  },
};
