import type { StorybookConfig } from '@storybook/react-vite';

// Storybook là executable specification dev-only (Sailwind learnings
// 2026-12-25, hợp đồng architect/QA mục 2.6): không vào bundle
// production, pin exact version trong devDependencies.
const config: StorybookConfig = {
  stories: ['../src/**/*.stories.@(ts|tsx)'],
  addons: ['@storybook/addon-docs', '@storybook/addon-a11y'],
  framework: { name: '@storybook/react-vite', options: {} },
  docs: { defaultName: 'Tài liệu' },
};

export default config;
