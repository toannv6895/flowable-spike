import type { Meta, StoryObj } from '@storybook/react-vite';
import { Chip } from './Chip';
import { UGLY } from '../stories/storyStates';

const meta = {
  title: 'Primitive/Chip',
  component: Chip,
  tags: ['autodocs'],
  args: { children: 'Chờ duyệt' },
} satisfies Meta<typeof Chip>;

export default meta;
type Story = StoryObj<typeof meta>;

export const One: Story = { args: { count: 1 } };
export const Active: Story = { args: { active: true, count: 12 } };
export const EmptyCount: Story = { args: { count: 0 } };
export const Disabled: Story = { args: { disabled: true, count: 3 } };
export const Ugly: Story = {
  args: { children: UGLY.longName, count: 1234567 },
};
export const English: Story = {
  args: { children: 'Pending approval', count: 12 },
  globals: { locale: 'en' },
};
export const Many: Story = {
  render: () => (
    <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
      <Chip active count={12}>Tất cả</Chip>
      <Chip count={5}>Chờ duyệt</Chip>
      <Chip count={3}>Đang xử lý</Chip>
      <Chip count={2}>Quá hạn</Chip>
      <Chip count={0}>Đã đóng</Chip>
    </div>
  ),
};
export const Keyboard: Story = {
  tags: ['keyboard-check'],
  render: () => (
    <div style={{ display: 'flex', gap: 8 }}>
      <Chip active>Tất cả</Chip>
      <Chip>Chờ duyệt</Chip>
    </div>
  ),
};
