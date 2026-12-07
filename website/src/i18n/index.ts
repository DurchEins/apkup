import { getBaseUrl } from '../utils/site';
import en from './en.json';
import de from './de.json';
import bg from './bg.json';
import ca from './ca.json';
import cs from './cs.json';
import da from './da.json';
import el from './el.json';
import es from './es.json';
import et from './et.json';
import fi from './fi.json';
import fr from './fr.json';
import ga from './ga.json';
import hr from './hr.json';
import hu from './hu.json';
import isDict from './is.json';
import it from './it.json';
import ja from './ja.json';
import lt from './lt.json';
import lv from './lv.json';
import mt from './mt.json';
import nb from './nb.json';
import nl from './nl.json';
import pl from './pl.json';
import pt from './pt.json';
import ro from './ro.json';
import ru from './ru.json';
import sk from './sk.json';
import sl from './sl.json';
import sq from './sq.json';
import sr from './sr.json';
import sv from './sv.json';
import tr from './tr.json';
import uk from './uk.json';
import zhCn from './zh-cn.json';

export const LOCALES = [
  'en', 'de', 'bg', 'ca', 'cs', 'da', 'el', 'es', 'et', 'fi',
  'fr', 'ga', 'hr', 'hu', 'is', 'it', 'ja', 'lt', 'lv', 'mt',
  'nb', 'nl', 'pl', 'pt', 'ro', 'ru', 'sk', 'sl', 'sq', 'sr',
  'sv', 'tr', 'uk', 'zh-cn',
] as const;
export const NON_DEFAULT_LOCALES = [
  'de', 'bg', 'ca', 'cs', 'da', 'el', 'es', 'et', 'fi',
  'fr', 'ga', 'hr', 'hu', 'is', 'it', 'ja', 'lt', 'lv', 'mt',
  'nb', 'nl', 'pl', 'pt', 'ro', 'ru', 'sk', 'sl', 'sq', 'sr',
  'sv', 'tr', 'uk', 'zh-cn',
] as const;
export type Locale = (typeof LOCALES)[number];
export const DEFAULT_LOCALE: Locale = 'en';

export interface LocaleMeta {
  code: string;
  nativeName: string;
  hreflang: string;
  screenshotDir: 'en' | 'de';
  changelogLang: 'en' | 'de';
}

export const LOCALE_META: Record<Locale, LocaleMeta> = {
  en: {
    code: 'EN',
    nativeName: 'English',
    hreflang: 'en',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  de: {
    code: 'DE',
    nativeName: 'Deutsch',
    hreflang: 'de',
    screenshotDir: 'de',
    changelogLang: 'de',
  },
  bg: {
    code: 'BG',
    nativeName: 'Български',
    hreflang: 'bg',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  ca: {
    code: 'CA',
    nativeName: 'Català',
    hreflang: 'ca',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  cs: {
    code: 'CS',
    nativeName: 'Čeština',
    hreflang: 'cs',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  da: {
    code: 'DA',
    nativeName: 'Dansk',
    hreflang: 'da',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  el: {
    code: 'EL',
    nativeName: 'Ελληνικά',
    hreflang: 'el',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  es: {
    code: 'ES',
    nativeName: 'Español',
    hreflang: 'es',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  et: {
    code: 'ET',
    nativeName: 'Eesti',
    hreflang: 'et',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  fi: {
    code: 'FI',
    nativeName: 'Suomi',
    hreflang: 'fi',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  fr: {
    code: 'FR',
    nativeName: 'Français',
    hreflang: 'fr',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  ga: {
    code: 'GA',
    nativeName: 'Gaeilge',
    hreflang: 'ga',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  hr: {
    code: 'HR',
    nativeName: 'Hrvatski',
    hreflang: 'hr',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  hu: {
    code: 'HU',
    nativeName: 'Magyar',
    hreflang: 'hu',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  is: {
    code: 'IS',
    nativeName: 'Íslenska',
    hreflang: 'is',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  it: {
    code: 'IT',
    nativeName: 'Italiano',
    hreflang: 'it',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  ja: {
    code: 'JA',
    nativeName: '日本語',
    hreflang: 'ja',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  lt: {
    code: 'LT',
    nativeName: 'Lietuvių',
    hreflang: 'lt',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  lv: {
    code: 'LV',
    nativeName: 'Latviešu',
    hreflang: 'lv',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  mt: {
    code: 'MT',
    nativeName: 'Malti',
    hreflang: 'mt',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  nb: {
    code: 'NB',
    nativeName: 'Norsk bokmål',
    hreflang: 'nb',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  nl: {
    code: 'NL',
    nativeName: 'Nederlands',
    hreflang: 'nl',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  pl: {
    code: 'PL',
    nativeName: 'Polski',
    hreflang: 'pl',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  pt: {
    code: 'PT',
    nativeName: 'Português',
    hreflang: 'pt',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  ro: {
    code: 'RO',
    nativeName: 'Română',
    hreflang: 'ro',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  ru: {
    code: 'RU',
    nativeName: 'Русский',
    hreflang: 'ru',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  sk: {
    code: 'SK',
    nativeName: 'Slovenčina',
    hreflang: 'sk',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  sl: {
    code: 'SL',
    nativeName: 'Slovenščina',
    hreflang: 'sl',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  sq: {
    code: 'SQ',
    nativeName: 'Shqip',
    hreflang: 'sq',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  sr: {
    code: 'SR',
    nativeName: 'Српски',
    hreflang: 'sr',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  sv: {
    code: 'SV',
    nativeName: 'Svenska',
    hreflang: 'sv',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  tr: {
    code: 'TR',
    nativeName: 'Türkçe',
    hreflang: 'tr',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  uk: {
    code: 'UK',
    nativeName: 'Українська',
    hreflang: 'uk',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
  'zh-cn': {
    code: 'ZH-CN',
    nativeName: '简体中文',
    hreflang: 'zh-CN',
    screenshotDir: 'en',
    changelogLang: 'en',
  },
};

export type TranslationDict = typeof en;

const DICTS: Record<Locale, Partial<TranslationDict>> = {
  en,
  de,
  bg,
  ca,
  cs,
  da,
  el,
  es,
  et,
  fi,
  fr,
  ga,
  hr,
  hu,
  is: isDict,
  it,
  ja,
  lt,
  lv,
  mt,
  nb,
  nl,
  pl,
  pt,
  ro,
  ru,
  sk,
  sl,
  sq,
  sr,
  sv,
  tr,
  uk,
  'zh-cn': zhCn,
};

function deepMergeWithFallback<T>(base: T, override: unknown): T {
  if (override === undefined || override === null) return base;
  if (Array.isArray(base)) {
    if (!Array.isArray(override) || override.length !== base.length) return base;
    return base.map((item, i) => deepMergeWithFallback(item, override[i])) as unknown as T;
  }
  if (typeof base === 'object' && base !== null) {
    if (typeof override !== 'object' || override === null || Array.isArray(override)) return base;
    const result: Record<string, unknown> = {};
    const ov = override as Record<string, unknown>;
    for (const key of Object.keys(base as Record<string, unknown>)) {
      result[key] = deepMergeWithFallback((base as Record<string, unknown>)[key], ov[key]);
    }
    return result as T;
  }
  return (typeof override === typeof base ? override : base) as T;
}

export function isLocale(value: string | undefined): value is Locale {
  return Boolean(value && (LOCALES as readonly string[]).includes(value));
}

export function getTranslations(lang: Locale = DEFAULT_LOCALE): TranslationDict {
  if (lang === 'en') return en;
  return deepMergeWithFallback(en, DICTS[lang]);
}

export function localePath(lang: Locale, subPath = ''): string {
  const base = getBaseUrl();
  const clean = subPath.replace(/^\/+/, '');
  return lang === 'en' ? `${base}${clean}` : `${base}${lang}/${clean}`;
}

export function absoluteLocaleUrl(
  lang: Locale,
  subPath = '',
  siteOrigin = 'https://durcheins.github.io',
): string {
  return `${siteOrigin}${localePath(lang, subPath)}`;
}
