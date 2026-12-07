import { defineConfig } from 'astro/config';

export default defineConfig({
  site: 'https://durcheins.github.io',
  base: '/apkup',
  outDir: '../docs',
  compressHTML: true,
  i18n: {
    defaultLocale: 'en',
    locales: [
      'en', 'de', 'bg', 'ca', 'cs', 'da', 'el', 'es', 'et', 'fi',
      'fr', 'ga', 'hr', 'hu', 'is', 'it', 'ja', 'lt', 'lv', 'mt',
      'nb', 'nl', 'pl', 'pt', 'ro', 'ru', 'sk', 'sl', 'sq', 'sr',
      'sv', 'tr', 'uk', 'zh-cn',
    ],
    routing: {
      prefixDefaultLocale: false,
    },
  },
});
