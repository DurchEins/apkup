import type { ImageMetadata } from 'astro';

import de01Updates from '../assets/screenshots/de/01_updates.png';
import de02Details from '../assets/screenshots/de/02_details.png';
import de03AppsList from '../assets/screenshots/de/03_apps_list.png';
import de04AppsGrid from '../assets/screenshots/de/04_apps_grid.png';
import de05AppDetails from '../assets/screenshots/de/05_app_details.png';
import de06SettingsSources from '../assets/screenshots/de/06_settings_sources.png';
import de07SettingsSchedule from '../assets/screenshots/de/07_settings_schedule.png';
import de08SettingsAbout from '../assets/screenshots/de/08_settings_about.png';
import de09WhatsNew from '../assets/screenshots/de/09_whats_new.png';
import de10History from '../assets/screenshots/de/10_history.png';

import en01Updates from '../assets/screenshots/en/01_updates.png';
import en02Details from '../assets/screenshots/en/02_details.png';
import en03AppsList from '../assets/screenshots/en/03_apps_list.png';
import en04AppsGrid from '../assets/screenshots/en/04_apps_grid.png';
import en05AppDetails from '../assets/screenshots/en/05_app_details.png';
import en06SettingsSources from '../assets/screenshots/en/06_settings_sources.png';
import en07SettingsSchedule from '../assets/screenshots/en/07_settings_schedule.png';
import en08SettingsAbout from '../assets/screenshots/en/08_settings_about.png';
import en09WhatsNew from '../assets/screenshots/en/09_whats_new.png';
import en10History from '../assets/screenshots/en/10_history.png';

export type ScreenshotDir = 'en' | 'de';

export type ShowcaseScreenId =
  | 'updates'
  | 'details'
  | 'apps-list'
  | 'apps-grid'
  | 'app-actions'
  | 'sources'
  | 'schedule'
  | 'about'
  | 'whats-new'
  | 'history';

export interface LocalizedScreenshotPair {
  en: ImageMetadata;
  de: ImageMetadata;
}

export const HERO_SCREENSHOTS: LocalizedScreenshotPair = {
  en: en01Updates,
  de: de01Updates,
};

export const SHOWCASE_SCREENSHOTS: Record<ShowcaseScreenId, LocalizedScreenshotPair> = {
  updates: { en: en01Updates, de: de01Updates },
  details: { en: en02Details, de: de02Details },
  'apps-list': { en: en03AppsList, de: de03AppsList },
  'apps-grid': { en: en04AppsGrid, de: de04AppsGrid },
  'app-actions': { en: en05AppDetails, de: de05AppDetails },
  sources: { en: en06SettingsSources, de: de06SettingsSources },
  schedule: { en: en07SettingsSchedule, de: de07SettingsSchedule },
  about: { en: en08SettingsAbout, de: de08SettingsAbout },
  'whats-new': { en: en09WhatsNew, de: de09WhatsNew },
  history: { en: en10History, de: de10History },
};

export function getHeroScreenshot(dir: string): ImageMetadata {
  return dir === 'de' ? HERO_SCREENSHOTS.de : HERO_SCREENSHOTS.en;
}

export function getShowcaseScreenshot(id: string, dir: string): ImageMetadata {
  const pair = SHOWCASE_SCREENSHOTS[id as ShowcaseScreenId] ?? SHOWCASE_SCREENSHOTS.updates;
  return dir === 'de' ? pair.de : pair.en;
}
