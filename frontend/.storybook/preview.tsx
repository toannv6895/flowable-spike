import type { Decorator, Preview } from '@storybook/react-vite';
import { applyDesignTokens } from '../src/designSystem';
import { setLocale, type AppLocale } from '../src/i18n';
// Cùng thứ tự cascade với main.tsx: primitive nền trước, CSS theo màn sau.
import '../src/ui/ui.css';
import '../src/styles.css';

applyDesignTokens();

const withLocale: Decorator = (Story, context) => {
  const locale = (context.globals.locale ?? 'vi') as AppLocale;
  setLocale(locale);
  return (
    <div
      lang={locale === 'vi' ? 'vi' : 'en'}
      style={{ maxWidth: 1100, margin: '0 auto', padding: 24 }}
    >
      <Story />
    </div>
  );
};

const preview: Preview = {
  decorators: [withLocale],
  globalTypes: {
    locale: {
      description: 'Ngôn ngữ giao diện',
      defaultValue: 'vi',
      toolbar: {
        title: 'Ngôn ngữ',
        items: [
          { value: 'vi', title: 'Tiếng Việt' },
          { value: 'en', title: 'English' },
        ],
        dynamicTitle: true,
      },
    },
  },
  parameters: {
    layout: 'fullscreen',
    // Axe là cổng cứng: violation = fail. Miễn trừ chỉ theo từng story
    // qua src/stories/axe-exemptions.json (rule + lý do + issue + hạn),
    // không tắt rule toàn cục ở đây (seeded defect S14).
    a11y: { test: 'error' },
    viewport: {
      options: {
        desktop: {
          name: 'Desktop 1440x900',
          styles: { width: '1440px', height: '900px' },
          type: 'desktop',
        },
      },
    },
  },
  initialGlobals: { viewport: { value: 'desktop', isRotated: false } },
};

export default preview;
