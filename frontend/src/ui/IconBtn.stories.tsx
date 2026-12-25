import type { Meta, StoryObj } from '@storybook/react-vite';
import { CanonicalIcon } from '../icons';
import { IconBtn } from './IconBtn';

const meta = {
  title: 'Primitive/IconBtn',
  component: IconBtn,
  tags: ['autodocs'],
  args: {
    label: 'Làm mới',
    icon: <CanonicalIcon action="refresh" />,
    dataIcon: 'refresh',
  },
} satisfies Meta<typeof IconBtn>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Refresh: Story = {};
export const Active: Story = {
  args: {
    label: 'Lọc',
    icon: <CanonicalIcon action="filter" />,
    dataIcon: 'filter',
    active: true,
  },
};
export const Danger: Story = {
  args: {
    label: 'Xoá',
    icon: <CanonicalIcon action="trash" />,
    dataIcon: 'trash',
    danger: true,
  },
};
export const Disabled: Story = { args: { disabled: true } };
export const English: Story = {
  args: { label: 'Refresh' },
  globals: { locale: 'en' },
};
export const ManyUtilities: Story = {
  render: () => (
    <div style={{ display: 'flex', gap: 4 }}>
      <IconBtn label="Làm mới" icon={<CanonicalIcon action="refresh" />}
        dataIcon="refresh" />
      <IconBtn label="Lọc" icon={<CanonicalIcon action="filter" />}
        dataIcon="filter" />
      <IconBtn label="Tìm kiếm" icon={<CanonicalIcon action="search" />}
        dataIcon="search" />
      <IconBtn label="Cài đặt" icon={<CanonicalIcon action="gear" />}
        dataIcon="gear" />
      <IconBtn label="Thao tác khác" icon={<CanonicalIcon action="more" />}
        dataIcon="more" />
    </div>
  ),
};
export const Keyboard: Story = {
  tags: ['keyboard-check'],
  render: () => (
    <div style={{ display: 'flex', gap: 4 }}>
      <IconBtn label="Làm mới" icon={<CanonicalIcon action="refresh" />}
        dataIcon="refresh" />
      <IconBtn label="Lọc" icon={<CanonicalIcon action="filter" />}
        dataIcon="filter" />
    </div>
  ),
};
