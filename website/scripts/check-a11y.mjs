import { readdirSync, readFileSync, statSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = dirname(fileURLToPath(import.meta.url));
const websiteDir = join(__dirname, '..');
const docsDir = join(websiteDir, '..', 'docs');
const tokensPath = join(websiteDir, 'src', 'styles', 'tokens.css');
const srcDir = join(websiteDir, 'src');

const errors = [];

function walk(dir, extFilter, out = []) {
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry);
    const st = statSync(full);
    if (st.isDirectory()) walk(full, extFilter, out);
    else if (!extFilter || full.endsWith(extFilter)) out.push(full);
  }
  return out;
}

function hexToRgb(hex) {
  const clean = hex.replace('#', '').trim();
  const full = clean.length === 3 ? clean.split('').map((c) => c + c).join('') : clean;
  const n = parseInt(full, 16);
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
}

function relLuminance([r, g, b]) {
  const lin = [r, g, b].map((c) => {
    const s = c / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  });
  return 0.2126 * lin[0] + 0.7152 * lin[1] + 0.0722 * lin[2];
}

function contrastRatio(hex1, hex2) {
  const l1 = relLuminance(hexToRgb(hex1));
  const l2 = relLuminance(hexToRgb(hex2));
  return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
}

function parseTokenThemes(css) {
  const themes = {};
  const blocks = [
    { name: 'dark', re: /:root,\s*\r?\n?\[data-theme='dark'\]\s*\{([\s\S]*?)\}/ },
    { name: 'light', re: /\[data-theme='light'\]\s*\{([\s\S]*?)\}/ },
    { name: 'a11y-dark', re: /\[data-theme='dark'\]\[data-a11y='true'\]\s*\{([\s\S]*?)\}/ },
    { name: 'a11y-light', re: /\[data-theme='light'\]\[data-a11y='true'\]\s*\{([\s\S]*?)\}/ },
  ];
  for (const b of blocks) {
    const m = css.match(b.re);
    if (!m) {
      errors.push(`tokens.css: Missing ${b.name} theme block`);
      continue;
    }
    const vars = {};
    for (const line of m[1].split(/\r?\n/)) {
      const vm = line.match(/--([a-z0-9-]+)\s*:\s*(#[0-9a-fA-F]{3,6})\s*;/);
      if (vm) vars[vm[1]] = vm[2].toLowerCase();
    }
    themes[b.name] = vars;
  }
  return themes;
}

function auditTokens() {
  const css = readFileSync(tokensPath, 'utf8');
  const themes = parseTokenThemes(css);
  const pairs = [
    ['text', 'bg'],
    ['text', 'surface'],
    ['text', 'surface-low'],
    ['text', 'surface-high'],
    ['text-muted', 'bg'],
    ['text-muted', 'surface'],
    ['text-muted', 'surface-low'],
    ['text-muted', 'surface-high'],
    ['accent', 'bg'],
    ['accent', 'surface'],
    ['accent', 'surface-low'],
    ['accent', 'surface-high'],
    ['accent-ink', 'accent'],
    ['accent-soft-ink', 'accent-soft'],
    ['tertiary-soft-ink', 'tertiary-soft'],
    ['danger', 'danger-soft'],
    ['danger', 'bg'],
    ['danger', 'surface-low'],
    ['tertiary', 'bg'],
    ['tertiary', 'surface-low'],
    ['danger-btn-ink', 'danger-btn-bg'],
    ['danger-btn-ink', 'danger-btn-hover'],
    ['badge-purple-ink', 'badge-purple-bg'],
    ['badge-blue-ink', 'badge-blue-bg'],
  ];

  // Explicit Wiki search token pairs: text contrast (>= 4.5:1 AA / >= 7.0:1 AAA)
  // and non-text indicator contrast (>= 3.0:1 WCAG 1.4.11) across all four themes.
  const wikiSearchTextPairs = [
    { fg: 'accent-soft-ink', bg: 'accent-soft', usage: 'mark.wk-hit & .wiki-subnav a.is-search-active-sub' },
    { fg: 'accent-ink', bg: 'accent', usage: 'mark.wk-hit.is-current & .wk-nav-badge' },
    { fg: 'text', bg: 'surface-low', usage: '.wiki-nav-group.has-search-hits / .wiki-subnav a.has-search-hits' },
    { fg: 'text', bg: 'surface', usage: '.wiki-nav-group.has-search-hits > summary & .wiki-nav-super.has-search-hits' },
    { fg: 'text-muted', bg: 'surface-low', usage: '.no-search-hits nav links on --surface-low' },
    { fg: 'text-muted', bg: 'surface', usage: '.no-search-hits nav items on --surface' },
  ];

  const wikiSearchNonTextPairs = [
    { fg: 'accent', bg: 'bg', usage: 'mark.wk-hit.is-current focus/active ring on --bg' },
    { fg: 'accent', bg: 'surface-low', usage: '.has-search-hits & .is-search-active-sub accent bar on --surface-low' },
    { fg: 'accent', bg: 'surface', usage: '.has-search-hits summary/super accent bar on --surface' },
  ];

  // Explicit checklist checkbox & danger button border non-text contrast pairs (>= 3.0:1 WCAG 1.4.11)
  const checklistNonTextPairs = [
    { fg: 'danger', bg: 'bg', usage: '#kao-steps-list .sl-num unchecked checkbox border on --bg' },
    { fg: 'tertiary', bg: 'bg', usage: '#kao-steps-list li.is-done .sl-num checked checkbox border on --bg' },
    { fg: 'danger-btn-border', bg: 'bg', usage: '.btn-danger / .pill-danger border on --bg' },
    { fg: 'danger-btn-border', bg: 'surface-low', usage: '.btn-danger / .pill-danger border on --surface-low' },
  ];

  for (const [themeName, vars] of Object.entries(themes)) {
    const minRatio = themeName.startsWith('a11y-') ? 7.0 : 4.5;
    const levelLabel = minRatio >= 7.0 ? 'WCAG AAA' : 'WCAG AA';
    for (const [fg, bg] of pairs) {
      if (!vars[fg] || !vars[bg]) {
        errors.push(`tokens.css [${themeName}]: Missing token --${fg} or --${bg}`);
        continue;
      }
      const ratio = contrastRatio(vars[fg], vars[bg]);
      if (ratio < minRatio) {
        errors.push(
          `tokens.css [${themeName}]: --${fg} (${vars[fg]}) on --${bg} (${vars[bg]}) = ${ratio.toFixed(2)}:1 (< ${minRatio}:1 ${levelLabel})`
        );
      }
    }

    for (const { fg, bg, usage } of wikiSearchTextPairs) {
      if (!vars[fg] || !vars[bg]) {
        errors.push(`tokens.css [${themeName}] (wiki search): Missing token --${fg} or --${bg} for ${usage}`);
        continue;
      }
      const ratio = contrastRatio(vars[fg], vars[bg]);
      if (ratio < minRatio) {
        errors.push(
          `tokens.css [${themeName}] (wiki search ${usage}): --${fg} (${vars[fg]}) on --${bg} (${vars[bg]}) = ${ratio.toFixed(2)}:1 (< ${minRatio}:1 ${levelLabel})`
        );
      }
    }

    for (const { fg, bg, usage } of wikiSearchNonTextPairs) {
      if (!vars[fg] || !vars[bg]) {
        errors.push(`tokens.css [${themeName}] (wiki search non-text): Missing token --${fg} or --${bg} for ${usage}`);
        continue;
      }
      const ratio = contrastRatio(vars[fg], vars[bg]);
      if (ratio < 3.0) {
        errors.push(
          `tokens.css [${themeName}] (wiki search non-text ${usage}): --${fg} (${vars[fg]}) on --${bg} (${vars[bg]}) = ${ratio.toFixed(2)}:1 (< 3.0:1 WCAG 1.4.11)`
        );
      }
    }

    for (const { fg, bg, usage } of checklistNonTextPairs) {
      if (!vars[fg] || !vars[bg]) {
        errors.push(`tokens.css [${themeName}] (checklist non-text): Missing token --${fg} or --${bg} for ${usage}`);
        continue;
      }
      const ratio = contrastRatio(vars[fg], vars[bg]);
      if (ratio < 3.0) {
        errors.push(
          `tokens.css [${themeName}] (checklist non-text ${usage}): --${fg} (${vars[fg]}) on --${bg} (${vars[bg]}) = ${ratio.toFixed(2)}:1 (< 3.0:1 WCAG 1.4.11)`
        );
      }
    }
  }
}

function checkGoogleLockChecklistStyles() {
  const googleLockPath = join(srcDir, 'views', 'GoogleLockPage.astro');
  const content = readFileSync(googleLockPath, 'utf8');
  const styleBlocks = content.match(/<style[\s\S]*?<\/style>/g) || [];
  const css = styleBlocks.join('\n').replace(/\/\*[\s\S]*?\*\//g, '');

  const checkboxRuleMatch = css.match(/(?:^|\n)\s*#kao-steps-list\s+\.sl-num\s*\{([^}]*)\}/);
  if (!checkboxRuleMatch) {
    errors.push('src/views/GoogleLockPage.astro: Missing #kao-steps-list .sl-num rule');
  } else {
    const body = checkboxRuleMatch[1];
    if (/\bborder\s*:\s*(?:none|0(?:px)?)\b/i.test(body)) {
      errors.push('src/views/GoogleLockPage.astro: #kao-steps-list .sl-num must not use border: none (violates WCAG 1.4.11)');
    }
    if (!/\bborder\s*:[^;]*\bsolid\b/i.test(body)) {
      errors.push('src/views/GoogleLockPage.astro: #kao-steps-list .sl-num must define a visible solid border (WCAG 1.4.11)');
    }
  }

  const dangerNumMatch = css.match(/(?:^|\n)\s*\.sl-num-danger\s*\{([^}]*)\}/);
  if (!dangerNumMatch || !/var\(--danger\)/.test(dangerNumMatch[1]) || !/var\(--danger-soft\)/.test(dangerNumMatch[1])) {
    errors.push('src/views/GoogleLockPage.astro: .sl-num-danger must use var(--danger) and var(--danger-soft)');
  }

  const doneNumMatch = css.match(/(?:^|\n)\s*#kao-steps-list\s+li\.is-done\s+\.sl-num\s*\{([^}]*)\}/);
  if (
    !doneNumMatch ||
    !/var\(--tertiary\)/.test(doneNumMatch[1]) ||
    !/var\(--tertiary-soft\)/.test(doneNumMatch[1]) ||
    !/var\(--tertiary-soft-ink\)/.test(doneNumMatch[1])
  ) {
    errors.push(
      'src/views/GoogleLockPage.astro: #kao-steps-list li.is-done .sl-num must use var(--tertiary), var(--tertiary-soft), and var(--tertiary-soft-ink)'
    );
  }

  const a11yBorderMatch = css.match(/:global\(\[data-a11y=['"]true['"]\]\)\s+#kao-steps-list\s+\.sl-num\s*\{([^}]*)\}/);
  if (!a11yBorderMatch || !/\bborder-width\s*:\s*1\.5px\b/i.test(a11yBorderMatch[1])) {
    errors.push(
      "src/views/GoogleLockPage.astro: Missing :global([data-a11y='true']) #kao-steps-list .sl-num with border-width: 1.5px"
    );
  }

  // Ensure danger/badge classes use semantic AAA tokens instead of hardcoded hex/rgba text colors
  const globalCss = readFileSync(join(srcDir, 'styles', 'global.css'), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
  const changelogRaw = readFileSync(join(srcDir, 'views', 'ChangelogPage.astro'), 'utf8');
  const changelogCss = (changelogRaw.match(/<style[\s\S]*?<\/style>/g) || []).join('\n').replace(/\/\*[\s\S]*?\*\//g, '');

  const requiredTokenRules = [
    { label: 'global.css .pill-danger', source: globalCss, re: /(?:^|\n)\s*\.pill-danger\s*\{([^}]*)\}/, tokens: ['--danger-soft', '--danger'] },
    { label: 'global.css .btn-danger', source: globalCss, re: /(?:^|\n)\s*\.btn-danger\s*\{([^}]*)\}/, tokens: ['--danger-btn-bg', '--danger-btn-ink'] },
    { label: 'GoogleLockPage.astro .kao-td-bad', source: css, re: /(?:^|\n)\s*\.kao-td-bad\s*\{([^}]*)\}/, tokens: ['--danger'] },
    { label: 'GoogleLockPage.astro .kao-trap-result', source: css, re: /(?:^|\n)\s*\.kao-trap-result\s*\{([^}]*)\}/, tokens: ['--danger'] },
    { label: 'GoogleLockPage.astro .kao-checker-result', source: css, re: /(?:^|\n)\s*\.kao-checker-result\s*\{([^}]*)\}/, tokens: ['--danger'] },
    { label: 'GoogleLockPage.astro .kao-quick-jump', source: css, re: /(?:^|\n)\s*\.kao-quick-jump\s*\{([^}]*)\}/, tokens: ['--danger-btn-bg', '--danger-btn-ink'] },
    { label: 'ChangelogPage.astro .pill-purple', source: changelogCss, re: /(?:^|\n)\s*\.pill-purple\s*\{([^}]*)\}/, tokens: ['--badge-purple-bg', '--badge-purple-ink'] },
    { label: 'ChangelogPage.astro .pill-blue', source: changelogCss, re: /(?:^|\n)\s*\.pill-blue\s*\{([^}]*)\}/, tokens: ['--badge-blue-bg', '--badge-blue-ink'] },
  ];
  for (const rule of requiredTokenRules) {
    const m = rule.source.match(rule.re);
    if (!m) {
      errors.push(`${rule.label}: Missing CSS rule`);
      continue;
    }
    for (const tok of rule.tokens) {
      if (!m[1].includes(`var(${tok})`)) {
        errors.push(`${rule.label}: Must reference var(${tok}) for WCAG AAA high-contrast support`);
      }
    }
  }
}

function checkWikiSearchStyles() {
  const wikiPagePath = join(srcDir, 'views', 'WikiPage.astro');
  const content = readFileSync(wikiPagePath, 'utf8');
  const styleBlocks = content.match(/<style[\s\S]*?<\/style>/g) || [];
  const css = styleBlocks.join('\n');

  const noHitOpacityRe = /\.no-search-hits[^{]*\{[^}]*\bopacity\s*:\s*([0-9.]+)/gi;
  let m;
  while ((m = noHitOpacityRe.exec(css)) !== null) {
    const val = parseFloat(m[1]);
    if (!Number.isNaN(val) && val < 1) {
      errors.push(`src/views/WikiPage.astro: .no-search-hits lowers opacity to ${val} (breaks WCAG 1.4.3 contrast)`);
    }
  }

  const markHitMatch = css.match(/mark\.wk-hit\s*\{([^}]*)\}/);
  if (!markHitMatch || !/var\(--accent-soft\)/.test(markHitMatch[1]) || !/var\(--accent-soft-ink\)/.test(markHitMatch[1])) {
    errors.push('src/views/WikiPage.astro: mark.wk-hit must use var(--accent-soft) and var(--accent-soft-ink)');
  }

  const currentHitMatch = css.match(/mark\.wk-hit\.is-current\s*\{([^}]*)\}/);
  if (!currentHitMatch || !/var\(--accent\)/.test(currentHitMatch[1]) || !/var\(--accent-ink\)/.test(currentHitMatch[1])) {
    errors.push('src/views/WikiPage.astro: mark.wk-hit.is-current must use var(--accent) and var(--accent-ink)');
  }
}

function checkDevModeHudStyles() {
  const globalCssPath = join(srcDir, 'styles', 'global.css');
  const css = readFileSync(globalCssPath, 'utf8');
  const hudBg = '#121316';

  const hudBlockMatch = css.match(/(?:^|\n)\.dev-mode-hud\s*\{([^}]*)\}/);
  if (!hudBlockMatch) {
    errors.push('src/styles/global.css: Missing .dev-mode-hud rule');
  } else {
    const body = hudBlockMatch[1];
    if (/var\(--accent\)/.test(body)) {
      errors.push('src/styles/global.css: .dev-mode-hud must not use theme-dependent var(--accent) on dark HUD background');
    }
    const accentMatch = body.match(/--dev-hud-accent\s*:\s*(#[0-9a-fA-F]{3,6})\s*;/);
    const mutedMatch = body.match(/--dev-hud-muted\s*:\s*(#[0-9a-fA-F]{3,6})\s*;/);
    if (!accentMatch) {
      errors.push('src/styles/global.css: .dev-mode-hud must define --dev-hud-accent');
    } else {
      const ratio = contrastRatio(accentMatch[1], hudBg);
      if (ratio < 4.5) {
        errors.push(`src/styles/global.css: .dev-mode-hud --dev-hud-accent (${accentMatch[1]}) on ${hudBg} = ${ratio.toFixed(2)}:1 (< 4.5:1 WCAG AA)`);
      }
    }
    if (!mutedMatch) {
      errors.push('src/styles/global.css: .dev-mode-hud must define --dev-hud-muted');
    } else {
      const ratio = contrastRatio(mutedMatch[1], hudBg);
      if (ratio < 4.5) {
        errors.push(`src/styles/global.css: .dev-mode-hud --dev-hud-muted (${mutedMatch[1]}) on ${hudBg} = ${ratio.toFixed(2)}:1 (< 4.5:1 WCAG AA)`);
      }
    }
  }

  const a11yHudMatch = css.match(/\[data-a11y=['"]true['"]\]\s+\.dev-mode-hud\s*\{([^}]*)\}/);
  if (!a11yHudMatch) {
    errors.push("src/styles/global.css: Missing [data-a11y='true'] .dev-mode-hud AAA override");
  } else {
    const body = a11yHudMatch[1];
    const accentMatch = body.match(/--dev-hud-accent\s*:\s*(#[0-9a-fA-F]{3,6})\s*;/);
    const mutedMatch = body.match(/--dev-hud-muted\s*:\s*(#[0-9a-fA-F]{3,6})\s*;/);
    if (!accentMatch) {
      errors.push("src/styles/global.css: [data-a11y='true'] .dev-mode-hud must define --dev-hud-accent");
    } else {
      const ratio = contrastRatio(accentMatch[1], hudBg);
      if (ratio < 7.0) {
        errors.push(`src/styles/global.css: [data-a11y='true'] .dev-mode-hud --dev-hud-accent (${accentMatch[1]}) on ${hudBg} = ${ratio.toFixed(2)}:1 (< 7.0:1 WCAG AAA)`);
      }
    }
    if (!mutedMatch) {
      errors.push("src/styles/global.css: [data-a11y='true'] .dev-mode-hud must define --dev-hud-muted");
    } else {
      const ratio = contrastRatio(mutedMatch[1], hudBg);
      if (ratio < 7.0) {
        errors.push(`src/styles/global.css: [data-a11y='true'] .dev-mode-hud --dev-hud-muted (${mutedMatch[1]}) on ${hudBg} = ${ratio.toFixed(2)}:1 (< 7.0:1 WCAG AAA)`);
      }
    }
  }

  const headMatch = css.match(/(?:^|\n)\.dev-hud-head\s*\{([^}]*)\}/);
  if (!headMatch || !/var\(--dev-hud-accent\)/.test(headMatch[1]) || /var\(--accent\)/.test(headMatch[1])) {
    errors.push('src/styles/global.css: .dev-hud-head must use var(--dev-hud-accent) instead of var(--accent)');
  }

  const closeBtnMatch = css.match(/(?:^|\n)\.dev-hud-head\s+button\s*\{([^}]*)\}/);
  if (!closeBtnMatch) {
    errors.push('src/styles/global.css: Missing .dev-hud-head button rule');
  } else {
    const body = closeBtnMatch[1];
    const minW = body.match(/\bmin-width\s*:\s*([0-9.]+)px/i);
    const minH = body.match(/\bmin-height\s*:\s*([0-9.]+)px/i);
    if (!minW || parseFloat(minW[1]) < 24 || !minH || parseFloat(minH[1]) < 24) {
      errors.push('src/styles/global.css: .dev-hud-head button must have min-width >= 24px and min-height >= 24px (WCAG 2.5.8)');
    }
    if (!/var\(--dev-hud-muted\)/.test(body)) {
      errors.push('src/styles/global.css: .dev-hud-head button must use var(--dev-hud-muted)');
    }
  }

  const gridMatch = css.match(/(?:^|\n)\.dev-hud-grid\s*\{([^}]*)\}/);
  if (!gridMatch || !/var\(--dev-hud-muted\)/.test(gridMatch[1])) {
    errors.push('src/styles/global.css: .dev-hud-grid must use var(--dev-hud-muted)');
  }
}

function checkHeadingWrappingStyles() {
  const globalCssPath = join(srcDir, 'styles', 'global.css');
  const globalCss = readFileSync(globalCssPath, 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');

  const headingRuleMatch = globalCss.match(/(?:^|\n)\s*h1\s*,\s*h2\s*,\s*h3\s*\{([^}]*)\}/);
  if (!headingRuleMatch) {
    errors.push('src/styles/global.css: Missing shared h1, h2, h3 rule');
  } else {
    const body = headingRuleMatch[1];
    if (!/\boverflow-wrap\s*:\s*break-word\s*;/i.test(body)) {
      errors.push('src/styles/global.css: h1, h2, h3 must define overflow-wrap: break-word (WCAG 1.4.10 / 1.4.12)');
    }
    if (!/-webkit-hyphens\s*:\s*auto\s*;/i.test(body)) {
      errors.push('src/styles/global.css: h1, h2, h3 must define -webkit-hyphens: auto (WCAG 1.4.10 / 1.4.12)');
    }
    if (!/(?:^|[\s;])hyphens\s*:\s*auto\s*;/i.test(body)) {
      errors.push('src/styles/global.css: h1, h2, h3 must define hyphens: auto (WCAG 1.4.10 / 1.4.12)');
    }
  }

  const checkNoOverride = (relFile, selectorRe, label) => {
    const fullPath = join(srcDir, ...relFile.split('/'));
    const raw = readFileSync(fullPath, 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
    const m = raw.match(selectorRe);
    if (m) {
      const body = m[1];
      if (/\boverflow-wrap\s*:\s*normal\b/i.test(body)) {
        errors.push(`src/${relFile}: ${label} must not override overflow-wrap with normal (WCAG 1.4.10 / 1.4.12)`);
      }
      if (/\b(?:-webkit-)?hyphens\s*:\s*(?:manual|none)\b/i.test(body)) {
        errors.push(`src/${relFile}: ${label} must not disable hyphens: auto with manual/none (WCAG 1.4.10 / 1.4.12)`);
      }
    }
  };

  checkNoOverride('styles/global.css', /(?:^|\n)\s*\.section-title\s*\{([^}]*)\}/, '.section-title');
  checkNoOverride('components/Hero.astro', /(?:^|\n)\s*\.hero-title\s*\{([^}]*)\}/, '.hero-title');
  checkNoOverride('views/AccessibilityPage.astro', /(?:^|\n)\s*\.a11y-title\s*\{([^}]*)\}/, '.a11y-title');
}

function extractForcedColorsBlocks(cssText) {
  const cleaned = cssText.replace(/\/\*[\s\S]*?\*\//g, '');
  const blocks = [];
  const re = /@media\s*\(\s*forced-colors\s*:\s*active\s*\)\s*\{/gi;
  let m;
  while ((m = re.exec(cleaned)) !== null) {
    let depth = 1;
    let i = m.index + m[0].length;
    while (i < cleaned.length && depth > 0) {
      if (cleaned[i] === '{') depth++;
      else if (cleaned[i] === '}') depth--;
      i++;
    }
    blocks.push(cleaned.slice(m.index + m[0].length, i - 1));
  }
  return blocks.join('\n');
}

function checkForcedColorsStyles() {
  const globalCss = readFileSync(join(srcDir, 'styles', 'global.css'), 'utf8');
  const globalFc = extractForcedColorsBlocks(globalCss);
  if (!globalFc) {
    errors.push('src/styles/global.css: Missing @media (forced-colors: active) block (WCAG 1.4.1 / 1.4.11)');
  } else {
    const requiredAttrs = [
      "[aria-selected='true']",
      "[aria-pressed='true']",
      "[aria-current='page']",
      "[aria-current='location']",
      "[aria-current='true']",
    ];
    for (const attr of requiredAttrs) {
      if (!globalFc.includes(attr)) {
        errors.push(`src/styles/global.css: @media (forced-colors: active) missing selector ${attr}`);
      }
    }
    for (const sysColor of ['Highlight', 'HighlightText', 'CanvasText']) {
      if (!new RegExp(`\\b${sysColor}\\b`).test(globalFc)) {
        errors.push(`src/styles/global.css: @media (forced-colors: active) must use CSS system color ${sysColor}`);
      }
    }
  }

  const componentChecks = [
    {
      rel: 'components/Navbar.astro',
      patterns: [/\.nav-links\s+a\.is-current::after/],
      desc: '.nav-links a.is-current::after forced-colors rule',
    },
    {
      rel: 'components/ScreenShowcase.astro',
      patterns: [/\.tab-btn\.is-active::after/],
      desc: '.tab-btn.is-active::after forced-colors rule',
    },
    {
      rel: 'views/GoogleLockPage.astro',
      patterns: [/\.kao-progress-fill\b/, /\.kao-table\.is-col-safe-hl\b/, /\bHighlight\b/],
      desc: '.kao-progress-fill & .kao-table.is-col-safe-hl forced-colors rules with Highlight',
    },
    {
      rel: 'views/WikiPage.astro',
      patterns: [/\.wiki-tab-btn\.is-active\b/, /\bHighlight\b/],
      desc: '.wiki-tab-btn.is-active forced-colors rule with Highlight',
    },
  ];

  for (const item of componentChecks) {
    const raw = readFileSync(join(srcDir, ...item.rel.split('/')), 'utf8');
    const fc = extractForcedColorsBlocks(raw);
    if (!fc || !item.patterns.every((re) => re.test(fc))) {
      errors.push(`src/${item.rel}: Missing ${item.desc} inside @media (forced-colors: active) (WCAG 1.4.1 / 1.4.11)`);
    }
  }
}

function stripTags(str) {
  return str.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
}

const STATUS_GLYPH_RE = /[✓◐✕⚠]/;

function stripAriaHiddenElements(fragment) {
  let prev = '';
  let current = fragment;
  const ariaHiddenRe = /<([a-z][a-z0-9-]*)\b[^>]*\baria-hidden=(["'])true\2[^>]*>[\s\S]*?<\/\1>/gi;
  while (current !== prev) {
    prev = current;
    current = current.replace(ariaHiddenRe, '');
  }
  return current;
}

function checkScopedThemeSelectors() {
  const astroFiles = walk(srcDir, '.astro');
  for (const file of astroFiles) {
    const content = readFileSync(file, 'utf8');
    const styleMatch = content.match(/<style[\s\S]*?<\/style>/g) || [];
    for (const block of styleMatch) {
      if (/is:global/.test(block)) continue;
      const lines = block.split(/\r?\n/);
      lines.forEach((line, idx) => {
        if (/\[data-theme=['"](light|dark)['"]\]/.test(line) && !/:global\s*\(/.test(line)) {
          errors.push(
            `${relative(websiteDir, file)}: Scoped <style> uses [data-theme=...] without :global() (match: "${line.trim()}" ~${idx})`
          );
        }
      });
    }
  }
}

function checkInfiniteAnimations() {
  const cssFiles = walk(srcDir, '.css');
  const astroFiles = walk(srcDir, '.astro');

  function scanCssChunk(filePath, cssText, lineOffset) {
    const rawLines = cssText.split(/\r?\n/);
    // Replace CSS comments with whitespace while preserving line breaks so indices and line numbers stay aligned.
    const stripped = cssText.replace(/\/\*[\s\S]*?\*\//g, (comment) => comment.replace(/[^\n]/g, ' '));
    const re = /\banimation(?:-iteration-count)?\s*:[^;{}]*\binfinite\b/gi;
    let m;
    while ((m = re.exec(stripped)) !== null) {
      const beforeMatch = stripped.slice(0, m.index);
      const startLineIdx = beforeMatch.split('\n').length - 1;
      const endLineIdx = startLineIdx + m[0].split('\n').length - 1;

      let allowed = false;
      for (let i = Math.max(0, startLineIdx - 1); i <= Math.min(rawLines.length - 1, endLineIdx); i++) {
        if (/\/\*\s*a11y-allow-infinite\b/i.test(rawLines[i])) {
          allowed = true;
          break;
        }
      }

      if (!allowed) {
        const lineNum = lineOffset + startLineIdx + 1;
        const snippet = m[0].replace(/\s+/g, ' ').trim();
        errors.push(
          `${relative(websiteDir, filePath)}:${lineNum}: Uncontrolled infinite CSS animation violates WCAG 2.2.2 (Pause, Stop, Hide): "${snippet}". Limit duration to <= 5s or add a pause control and mark with /* a11y-allow-infinite: <reason> */.`
        );
      }
    }
  }

  for (const file of cssFiles) {
    const content = readFileSync(file, 'utf8');
    scanCssChunk(file, content, 0);
  }

  for (const file of astroFiles) {
    const content = readFileSync(file, 'utf8');
    const styleRegex = /<style\b[^>]*>([\s\S]*?)<\/style>/gi;
    let sm;
    while ((sm = styleRegex.exec(content)) !== null) {
      const styleStartIdx = sm.index + sm[0].indexOf('>') + 1;
      const lineOffset = content.slice(0, styleStartIdx).split(/\r?\n/).length - 1;
      scanCssChunk(file, sm[1], lineOffset);
    }
  }
}

function checkHeaderHeightFeedbackLoop() {
  const cssFiles = walk(srcDir, '.css');
  const astroFiles = walk(srcDir, '.astro');
  const ruleRe = /([^{}]+)\{([^{}]*)\}/g;
  const feedbackDeclRe = /(?:^|;)\s*(?:min-)?(?:height|block-size)\s*:[^;]*var\(\s*--header-height\b/i;

  function scanCssChunk(filePath, cssText) {
    const stripped = cssText.replace(/\/\*[\s\S]*?\*\//g, '');
    ruleRe.lastIndex = 0;
    let m;
    while ((m = ruleRe.exec(stripped)) !== null) {
      const selectorList = m[1].trim();
      const declarations = m[2];
      const targetsHeaderOrNavInner = selectorList.split(',').some((sel) => {
        const subject = sel.trim().split(/[\s>+~]+/).pop() || '';
        return /(?:\.site-header|\.nav-inner)(?:$|[:.[])/.test(subject);
      });
      if (!targetsHeaderOrNavInner) continue;
      if (feedbackDeclRe.test(declarations)) {
        errors.push(
          `${relative(websiteDir, filePath)}: Selector "${selectorList.replace(/\s+/g, ' ')}" references --header-height in height/min-height (creates ResizeObserver feedback loop; use var(--header-min-height) instead, WCAG 2.2.2 / 2.4.11)`
        );
      }
    }
  }

  for (const file of cssFiles) {
    scanCssChunk(file, readFileSync(file, 'utf8'));
  }

  for (const file of astroFiles) {
    const content = readFileSync(file, 'utf8');
    const styleRegex = /<style\b[^>]*>([\s\S]*?)<\/style>/gi;
    let sm;
    while ((sm = styleRegex.exec(content)) !== null) {
      scanCssChunk(file, sm[1]);
    }
  }
}

function auditHtmlFiles() {
  const htmlFiles = walk(docsDir, '.html');
  if (htmlFiles.length < 90) {
    errors.push(`Expected >= 90 built HTML files in docs/, found ${htmlFiles.length}`);
  }
  let googleLockPageCount = 0;

  for (const file of htmlFiles) {
    const rel = relative(docsDir, file).replace(/\\/g, '/');
    const html = readFileSync(file, 'utf8');

    const langMatch = html.match(/<html[^>]*\blang="([^"]+)"/i);
    if (!langMatch) errors.push(`${rel}: Missing <html lang="...">`);

    const h1Count = (html.match(/<h1[\s>]/gi) || []).length;
    if (h1Count !== 1) errors.push(`${rel}: Expected exactly 1 <h1>, found ${h1Count}`);

    if (!/<main[^>]*\bid="main-content"/i.test(html)) {
      errors.push(`${rel}: Missing <main id="main-content">`);
    }
    if (!/<a[^>]*\bhref="#main-content"[^>]*>/i.test(html)) {
      errors.push(`${rel}: Missing skip-to-content link (#main-content)`);
    }
    if (!/accessibility\/["']/i.test(html)) {
      errors.push(`${rel}: Missing link to accessibility statement page`);
    }

    if (/\btabindex="[1-9][0-9]*"/i.test(html)) {
      errors.push(`${rel}: Positive tabindex found (disrupts keyboard order)`);
    }

    // Check non-blocking Google Fonts & early theme script ordering (BaseLayout pages)
    if (html.includes('fonts.googleapis.com')) {
      const themeScriptIdx = html.indexOf('__apkupApplyThemeMode');
      const fontsIdx = html.indexOf('fonts.googleapis.com');
      if (themeScriptIdx !== -1 && fontsIdx < themeScriptIdx) {
        errors.push(`${rel}: Google Fonts appears before __apkupApplyThemeMode inline script (delays theme/lang init)`);
      }
      const htmlWithoutNoscript = html.replace(/<noscript\b[^>]*>[\s\S]*?<\/noscript>/gi, '');
      const fontStylesheetRe = /<link\b[^>]*href=["']https:\/\/fonts\.googleapis\.com\/css2[^"']*["'][^>]*>/gi;
      let flm;
      let sawPrintFontLink = false;
      while ((flm = fontStylesheetRe.exec(htmlWithoutNoscript)) !== null) {
        const tag = flm[0];
        if (/\brel=["']stylesheet["']/i.test(tag)) {
          if (!/\bmedia=["']print["']/i.test(tag)) {
            errors.push(`${rel}: Render-blocking Google Fonts stylesheet without media="print": ${tag.slice(0, 120)}`);
          } else {
            sawPrintFontLink = true;
          }
        }
        if (/JetBrains\+Mono:wght@[0-9;]*600/.test(tag) || !/JetBrains\+Mono:wght@400;500;700(?=&|["'])/.test(tag)) {
          errors.push(`${rel}: Expected JetBrains+Mono:wght@400;500;700 in Google Fonts URL`);
        }
      }
      if (!sawPrintFontLink) {
        errors.push(`${rel}: Missing non-blocking Google Fonts <link rel="stylesheet" media="print" ...>`);
      }
      if (!/<noscript\b[^>]*>[\s\S]*?fonts\.googleapis\.com\/css2[\s\S]*?<\/noscript>/i.test(html)) {
        errors.push(`${rel}: Missing <noscript> fallback stylesheet for Google Fonts`);
      }
    }

    if (/assets\/screenshots\/(?:en|de)\//i.test(html)) {
      errors.push(`${rel}: Found unoptimized legacy assets/screenshots/{en,de}/ reference (must use astro:assets _astro/)`);
    }

    // Disallow interactive controls, headings, or div containers nested inside <summary>
    const summaryRegex = /<summary\b[^>]*>([\s\S]*?)<\/summary>/gi;
    let sm;
    while ((sm = summaryRegex.exec(html)) !== null) {
      if (/<(a|button)\b/i.test(sm[1])) {
        errors.push(`${rel}: Nested interactive <a|button> inside <summary>`);
      }
      if (/<(h[1-6]|div)\b/i.test(sm[1])) {
        errors.push(`${rel}: Nested heading (<h1-h6>) or <div> inside <summary>`);
      }
    }

    const imgRegex = /<img\b([^>]*)>/gi;
    let im;
    while ((im = imgRegex.exec(html)) !== null) {
      if (!/\balt="/i.test(im[1])) {
        errors.push(`${rel}: <img> missing alt attribute: <img ${im[1].slice(0, 80)}>`);
      }
    }

    const btnRegex = /<button\b([^>]*)>([\s\S]*?)<\/button>/gi;
    let bm;
    let sawSha256CopyBtn = false;
    while ((bm = btnRegex.exec(html)) !== null) {
      const attrs = bm[1];
      const text = stripTags(bm[2]);
      const ariaLabelMatch = attrs.match(/\baria-label="([^"]*)"/i);
      const ariaLabelValue = ariaLabelMatch ? ariaLabelMatch[1].trim() : '';
      const hasAriaLabel = ariaLabelValue.length > 0 || /\baria-labelledby="[^"]+"/i.test(attrs);
      if (!text && !hasAriaLabel) {
        errors.push(`${rel}: Empty <button> without text or aria-label: <button ${attrs.slice(0, 80)}>`);
      }
      if (/\bdata-copy-code\b/i.test(attrs)) {
        if (!ariaLabelValue || /^copy$/i.test(ariaLabelValue)) {
          errors.push(
            `${rel}: Copy-code <button> missing contextual aria-label: <button ${attrs.slice(0, 80)}>`
          );
        }
      }
      if (/\bid="copy-sha256-btn"/i.test(attrs)) {
        sawSha256CopyBtn = true;
        if (!ariaLabelValue || ariaLabelValue.length <= text.length) {
          errors.push(
            `${rel}: #copy-sha256-btn must have a descriptive aria-label longer than its visible text ("${text}") (WCAG 2.4.6)`
          );
        }
      }
      if (/\bid="showcase-zoom-btn"/i.test(attrs)) {
        const activeImgMatch =
          bm[2].match(/<span\b[^>]*\bclass="[^"]*\bis-active\b[^"]*"[^>]*>[\s\S]*?<img\b[^>]*\balt="([^"]*)"/i) ||
          bm[2].match(/<img\b[^>]*\balt="([^"]*)"/i);
        const firstImgAlt = activeImgMatch ? activeImgMatch[1].trim() : '';
        if (!firstImgAlt || !ariaLabelValue.includes(firstImgAlt)) {
          errors.push(
            `${rel}: #showcase-zoom-btn aria-label ("${ariaLabelValue}") must include the active screenshot alt text ("${firstImgAlt}")`
          );
        }
      }
    }
    if (/(?:^|\/)downloads\/index\.html$/i.test(rel) && !sawSha256CopyBtn) {
      errors.push(`${rel}: Downloads page missing #copy-sha256-btn button`);
    }

    // Check unlabelled visible inputs/textareas and hidden (.sr-only) labels on visible fields
    const labelInfoByFor = new Map();
    const labelRegex = /<label\b([^>]*)>/gi;
    let lm;
    while ((lm = labelRegex.exec(html)) !== null) {
      const lAttrs = lm[1];
      const forMatch = lAttrs.match(/\bfor="([^"]+)"/i);
      if (!forMatch) continue;
      const classMatch = lAttrs.match(/\bclass="([^"]*)"/i);
      const isSrOnly = Boolean(classMatch && /\bsr-only\b/.test(classMatch[1]));
      const prev = labelInfoByFor.get(forMatch[1]);
      labelInfoByFor.set(forMatch[1], {
        hasVisible: (prev?.hasVisible || false) || !isSrOnly,
        hasSrOnly: (prev?.hasSrOnly || false) || isSrOnly,
      });
    }

    const fieldRegex = /<(input|textarea)\b([^>]*)>/gi;
    let fm;
    while ((fm = fieldRegex.exec(html)) !== null) {
      const tag = fm[1].toLowerCase();
      const attrs = fm[2];
      if ((tag === 'input' && /\btype="hidden"/i.test(attrs)) || /\bhidden\b/i.test(attrs)) continue;
      const controlClassMatch = attrs.match(/\bclass="([^"]*)"/i);
      const isControlSrOnly = Boolean(controlClassMatch && /\bsr-only\b/.test(controlClassMatch[1]));
      const idMatch = attrs.match(/\bid="([^"]+)"/i);
      const labelInfo = idMatch ? labelInfoByFor.get(idMatch[1]) : undefined;
      const hasFor = Boolean(labelInfo);
      const hasAria = /\baria-label="[^"]+"/i.test(attrs) || /\baria-labelledby="[^"]+"/i.test(attrs);
      if (!hasFor && !hasAria) {
        errors.push(`${rel}: Unlabelled <${tag} ${attrs.slice(0, 80)}>`);
      }
      if (!isControlSrOnly && labelInfo && !labelInfo.hasVisible && labelInfo.hasSrOnly) {
        errors.push(
          `${rel}: Visible <${tag} id="${idMatch[1]}"> only has a .sr-only <label> (violates WCAG 3.3.2 visible label requirement)`
        );
      }
      if (tag === 'textarea' && !isControlSrOnly && !(labelInfo && labelInfo.hasVisible)) {
        errors.push(
          `${rel}: Visible <textarea ${attrs.slice(0, 80)}> missing visible <label for="..."> (violates WCAG 3.3.2)`
        );
      }
    }

    // Check that status glyphs (✓, ◐, ✕, ⚠) in <td> cells are hidden with aria-hidden="true"
    // and accompanied by a localized .sr-only label on comparison tables.
    const isGoogleLockPage = /(?:^|\/)sideloading\/google-lock\/index\.html$/i.test(rel);
    const isComparisonPage =
      /(?:^|\/)compare\/index\.html$/i.test(rel) || isGoogleLockPage;

    // Check that #kao-col-safe-th on Google Lock pages contains a native toggle button (WCAG 2.1.1 / 4.1.2)
    if (isGoogleLockPage) {
      const safeThMatch = html.match(/<th\b[^>]*\bid=["']kao-col-safe-th["'][^>]*>([\s\S]*?)<\/th>/i);
      if (!safeThMatch) {
        errors.push(`${rel}: Missing #kao-col-safe-th header cell`);
      } else {
        const toggleBtnMatch = safeThMatch[1].match(/<button\b([^>]*)>([\s\S]*?)<\/button>/i);
        if (!toggleBtnMatch) {
          errors.push(`${rel}: #kao-col-safe-th must contain a native <button type="button" aria-pressed="false"> (WCAG 2.1.1 / 4.1.2)`);
        } else {
          const btnAttrs = toggleBtnMatch[1];
          const btnText = stripTags(toggleBtnMatch[2]);
          if (!/\btype=["']button["']/i.test(btnAttrs)) {
            errors.push(`${rel}: #kao-col-safe-th toggle <button> missing type="button"`);
          }
          if (!/\baria-pressed=["']false["']/i.test(btnAttrs)) {
            errors.push(`${rel}: #kao-col-safe-th toggle <button> missing initial aria-pressed="false" (WCAG 4.1.2)`);
          }
          if (!btnText) {
            errors.push(`${rel}: #kao-col-safe-th toggle <button> missing accessible label text (WCAG 4.1.2)`);
          }
        }
      }
    }
    const tdRegex = /<td\b[^>]*>([\s\S]*?)<\/td>/gi;
    let tdm;
    while ((tdm = tdRegex.exec(html)) !== null) {
      const tdInner = tdm[1];
      const visibleContent = stripAriaHiddenElements(tdInner);
      if (STATUS_GLYPH_RE.test(visibleContent)) {
        errors.push(
          `${rel}: Unlabelled status glyph outside aria-hidden="true" in <td>: "${stripTags(tdInner).slice(0, 80)}"`
        );
      } else if (isComparisonPage && STATUS_GLYPH_RE.test(tdInner)) {
        const srMatch = tdInner.match(
          /<span\b[^>]*\bclass="[^"]*\bsr-only\b[^"]*"[^>]*>([\s\S]*?)<\/span>/i
        );
        if (!srMatch || !stripTags(srMatch[1])) {
          errors.push(
            `${rel}: Status glyph in <td> missing non-empty .sr-only label: "${stripTags(tdInner).slice(0, 80)}"`
          );
        }
      }
    }

    // Check semantic <h3> headings in Google Lock page (.kao-danger-item and .kao-trap-alert) (WCAG 1.3.1 / F2)
    if (/(?:^|\/)sideloading\/google-lock\/index\.html$/i.test(rel)) {
      const dangerItemRegex = /<div\b[^>]*\bclass="[^"]*\bkao-danger-item\b[^"]*"[^>]*>([\s\S]*?)<\/div>/gi;
      let dm;
      let dangerItemCount = 0;
      while ((dm = dangerItemRegex.exec(html)) !== null) {
        dangerItemCount++;
        const inner = dm[1];
        if (/^\s*<strong\b/i.test(inner)) {
          errors.push(`${rel}: .kao-danger-item #${dangerItemCount} uses direct <strong> instead of semantic <h3> (WCAG 1.3.1 / F2)`);
        }
        const h3Match = inner.match(/<h3\b[^>]*>([\s\S]*?)<\/h3>/i);
        if (!h3Match || !stripTags(h3Match[1])) {
          errors.push(`${rel}: .kao-danger-item #${dangerItemCount} missing non-empty <h3> heading (WCAG 1.3.1 / F2)`);
        }
      }
      if (dangerItemCount < 3) {
        errors.push(`${rel}: Expected >= 3 .kao-danger-item cards, found ${dangerItemCount}`);
      }

      const trapAlertMatch = html.match(/<div\b[^>]*\bclass="[^"]*\bkao-trap-alert\b[^"]*"[^>]*>/i);
      if (!trapAlertMatch) {
        errors.push(`${rel}: Missing .kao-trap-alert warning box`);
      } else {
        const afterTrapOpen = html.slice(trapAlertMatch.index + trapAlertMatch[0].length);
        if (/^\s*<strong\b/i.test(afterTrapOpen)) {
          errors.push(`${rel}: .kao-trap-alert uses direct <strong> instead of semantic <h3> (WCAG 1.3.1 / F2)`);
        }
        const trapH3Match = afterTrapOpen.match(/^\s*<h3\b([^>]*)>([\s\S]*?)<\/h3>/i);
        if (!trapH3Match) {
          errors.push(`${rel}: .kao-trap-alert missing leading semantic <h3> heading (WCAG 1.3.1 / F2)`);
        } else {
          const visibleTrapHeading = stripTags(stripAriaHiddenElements(trapH3Match[2]));
          if (!visibleTrapHeading) {
            errors.push(`${rel}: .kao-trap-alert <h3> has empty accessible name`);
          }
          if (STATUS_GLYPH_RE.test(visibleTrapHeading)) {
            errors.push(`${rel}: .kao-trap-alert <h3> contains unhidden status glyph outside aria-hidden="true": "${visibleTrapHeading}"`);
          }
        }

        const trapTabsMatch = afterTrapOpen.match(/<div\b([^>]*\bclass="[^"]*\bkao-trap-tabs\b[^"]*"[^>]*)>/i);
        if (trapTabsMatch) {
          const tabsAttrs = trapTabsMatch[1];
          const tabsAriaLabel = tabsAttrs.match(/\baria-label="([^"]*)"/i);
          const tabsAriaLabelledBy = tabsAttrs.match(/\baria-labelledby="([^"]*)"/i);
          if (tabsAriaLabel && STATUS_GLYPH_RE.test(tabsAriaLabel[1])) {
            errors.push(`${rel}: .kao-trap-tabs aria-label contains raw warning glyph ("${tabsAriaLabel[1]}")`);
          }
          if ((!tabsAriaLabel || !tabsAriaLabel[1].trim()) && (!tabsAriaLabelledBy || !tabsAriaLabelledBy[1].trim())) {
            errors.push(`${rel}: .kao-trap-tabs missing aria-labelledby or aria-label`);
          }
        }
      }
    }

    // Check that privacy summary grid uses two semantic <h2> headings and hides decorative ✓/✕ glyphs
    const isPrivacyPage = /(?:^|\/)privacy\/index\.html$/i.test(rel);
    if (isPrivacyPage) {
      const summaryGridMatch = html.match(
        /<article\b[^>]*\bclass="[^"]*\bpriv-summary-grid\b[^"]*"[^>]*>([\s\S]*?)<\/article>/i
      );
      if (!summaryGridMatch) {
        errors.push(`${rel}: Missing .priv-summary-grid <article> on privacy page`);
      } else {
        const summaryGridHtml = summaryGridMatch[1];
        const summaryH2Matches = [...summaryGridHtml.matchAll(/<h2\b[^>]*>([\s\S]*?)<\/h2>/gi)];
        if (summaryH2Matches.length !== 2) {
          errors.push(
            `${rel}: Expected exactly 2 <h2> headings in .priv-summary-grid, found ${summaryH2Matches.length} (WCAG 1.3.1)`
          );
        }
        for (const h2m of summaryH2Matches) {
          const h2Inner = h2m[1];
          const visibleText = stripTags(stripAriaHiddenElements(h2Inner));
          if (!visibleText) {
            errors.push(`${rel}: Empty <h2> heading in .priv-summary-grid (WCAG 1.3.1)`);
          }
          if (STATUS_GLYPH_RE.test(stripAriaHiddenElements(h2Inner))) {
            errors.push(
              `${rel}: Decorative status glyph outside aria-hidden="true" in .priv-summary-grid <h2>: "${stripTags(h2Inner).slice(0, 80)}"`
            );
          }
        }
        const visibleSummaryGrid = stripAriaHiddenElements(summaryGridHtml);
        if (/[✓✕]/.test(visibleSummaryGrid)) {
          errors.push(
            `${rel}: Visible ✓/✕ glyph outside aria-hidden="true" in .priv-summary-grid`
          );
        }
      }
    }

    // Check data tables for WCAG 1.3.1 semantics (<caption>, scope="col", <th scope="row">)
    // and WCAG 2.1.1 keyboard-focusable scroll containers (tabindex="0", role="region", aria-label)
    const tableRegex = /<table\b([^>]*)>([\s\S]*?)<\/table>/gi;
    let tm;
    let tableIndex = 0;
    while ((tm = tableRegex.exec(html)) !== null) {
      tableIndex++;
      const tableAttrs = tm[1];
      const tableInner = tm[2];
      const tableLabel = `<table${tableAttrs.slice(0, 60)}>`;

      const captionMatch = tableInner.match(/<caption\b[^>]*>([\s\S]*?)<\/caption>/i);
      if (!captionMatch || stripTags(captionMatch[1]).length === 0) {
        errors.push(`${rel}: Table #${tableIndex} (${tableLabel}) missing non-empty <caption> (WCAG 1.3.1)`);
      }

      const theadMatch = tableInner.match(/<thead\b[^>]*>([\s\S]*?)<\/thead>/i);
      if (!theadMatch) {
        errors.push(`${rel}: Table #${tableIndex} (${tableLabel}) missing <thead> (WCAG 1.3.1)`);
      } else {
        const theadThRegex = /<th\b([^>]*)>/gi;
        let thm;
        let theadThCount = 0;
        while ((thm = theadThRegex.exec(theadMatch[1])) !== null) {
          theadThCount++;
          if (!/\bscope=["']col["']/i.test(thm[1])) {
            errors.push(`${rel}: Table #${tableIndex} <thead> <th> #${theadThCount} missing scope="col" (WCAG 1.3.1)`);
          }
        }
        if (theadThCount === 0) {
          errors.push(`${rel}: Table #${tableIndex} <thead> has no <th scope="col"> headers (WCAG 1.3.1)`);
        }
      }

      const tbodyMatch = tableInner.match(/<tbody\b[^>]*>([\s\S]*?)<\/tbody>/i);
      if (tbodyMatch) {
        const rowRegex = /<tr\b[^>]*>([\s\S]*?)<\/tr>/gi;
        let rm;
        let rowIndex = 0;
        while ((rm = rowRegex.exec(tbodyMatch[1])) !== null) {
          rowIndex++;
          const firstCellMatch = rm[1].match(/<(th|td)\b([^>]*)>/i);
          if (!firstCellMatch) continue;
          const tag = firstCellMatch[1].toLowerCase();
          const cellAttrs = firstCellMatch[2];
          if (tag !== 'th' || !/\bscope=["']row["']/i.test(cellAttrs)) {
            errors.push(
              `${rel}: Table #${tableIndex} <tbody> row #${rowIndex} first cell must be <th scope="row"> (found <${tag}>) (WCAG 1.3.1)`
            );
          }
        }
      }

      // Check immediate scroll wrapper <div> preceding <table>
      const beforeTable = html.slice(Math.max(0, tm.index - 400), tm.index);
      const wrapMatch = beforeTable.match(/<div\b([^>]*)>\s*$/i);
      if (!wrapMatch) {
        errors.push(`${rel}: Table #${tableIndex} (${tableLabel}) missing scroll wrapper <div> (WCAG 2.1.1)`);
      } else {
        const wrapAttrs = wrapMatch[1];
        if (!/\btabindex=["']0["']/i.test(wrapAttrs)) {
          errors.push(`${rel}: Table #${tableIndex} scroll wrapper missing tabindex="0" (WCAG 2.1.1)`);
        }
        if (!/\brole=["']region["']/i.test(wrapAttrs)) {
          errors.push(`${rel}: Table #${tableIndex} scroll wrapper missing role="region" (WCAG 2.1.1)`);
        }
        const wrapAriaLabel = wrapAttrs.match(/\baria-label=["']([^"']*)["']/i);
        const hasWrapLabel =
          (wrapAriaLabel && wrapAriaLabel[1].trim().length > 0) ||
          /\baria-labelledby=["'][^"']+["']/i.test(wrapAttrs);
        if (!hasWrapLabel) {
          errors.push(`${rel}: Table #${tableIndex} scroll wrapper missing non-empty aria-label (WCAG 2.1.1)`);
        }
      }
    }
    // Check Google Lock checklist progressbar semantics (WCAG 4.1.2 / 1.3.1) and narrowed live region
    if (/(?:^|\/)sideloading\/google-lock\/index\.html$/i.test(rel)) {
      googleLockPageCount++;

      const progressWrapMatch = html.match(/<div\b([^>]*\bclass="[^"]*\bkao-progress-wrap\b[^"]*"[^>]*)>/i);
      if (!progressWrapMatch) {
        errors.push(`${rel}: Missing .kao-progress-wrap container`);
      } else if (/\baria-live=/i.test(progressWrapMatch[1])) {
        errors.push(`${rel}: .kao-progress-wrap must not have aria-live (would wrap interactive #kao-steps-reset button)`);
      }

      const progressLabelMatch = html.match(/<span\b[^>]*\bid="kao-progress-label"[^>]*>([\s\S]*?)<\/span>/i);
      if (!progressLabelMatch || stripTags(progressLabelMatch[1]).length === 0) {
        errors.push(`${rel}: Missing non-empty #kao-progress-label element for progressbar aria-labelledby (WCAG 4.1.2)`);
      }

      const stepsCountMatch = html.match(/<span\b([^>]*\bid="kao-steps-count"[^>]*)>/i);
      if (!stepsCountMatch) {
        errors.push(`${rel}: Missing #kao-steps-count status element`);
      } else {
        const countAttrs = stepsCountMatch[1];
        if (!/\baria-live="polite"/i.test(countAttrs)) {
          errors.push(`${rel}: #kao-steps-count missing aria-live="polite"`);
        }
        if (!/\baria-atomic="true"/i.test(countAttrs)) {
          errors.push(`${rel}: #kao-steps-count missing aria-atomic="true"`);
        }
      }

      const progressTrackMatch = html.match(/<div\b([^>]*\bclass="[^"]*\bkao-progress-track\b[^"]*"[^>]*)>/i);
      if (!progressTrackMatch) {
        errors.push(`${rel}: Missing .kao-progress-track progressbar element`);
      } else {
        const trackAttrs = progressTrackMatch[1];
        if (!/\bid="kao-steps-progress"/i.test(trackAttrs)) {
          errors.push(`${rel}: .kao-progress-track missing id="kao-steps-progress"`);
        }
        if (!/\brole="progressbar"/i.test(trackAttrs)) {
          errors.push(`${rel}: .kao-progress-track missing role="progressbar" (WCAG 4.1.2 / F59)`);
        }
        if (!/\baria-valuemin="0"/i.test(trackAttrs)) {
          errors.push(`${rel}: .kao-progress-track missing aria-valuemin="0" (WCAG 4.1.2)`);
        }
        if (!/\baria-valuemax="4"/i.test(trackAttrs)) {
          errors.push(`${rel}: .kao-progress-track missing aria-valuemax="4" (WCAG 4.1.2)`);
        }
        if (!/\baria-valuenow="[0-4]"/i.test(trackAttrs)) {
          errors.push(`${rel}: .kao-progress-track missing valid aria-valuenow (0-4) (WCAG 4.1.2)`);
        }
        if (!/\baria-labelledby="kao-progress-label"/i.test(trackAttrs)) {
          errors.push(`${rel}: .kao-progress-track missing aria-labelledby="kao-progress-label" (WCAG 4.1.2 / ARIA16)`);
        }
        if (!/\baria-valuetext="[^"]+"/i.test(trackAttrs)) {
          errors.push(`${rel}: .kao-progress-track missing non-empty aria-valuetext (WCAG 4.1.2)`);
        }
      }
    }

    if (/(?:^|\/)wiki\/index\.html$/i.test(rel)) {
      const chapterLinkMatches = html.match(/<a\b[^>]*\bdata-wiki-chapter-link=[^>]*>/gi) || [];
      const currentChapterLinks = chapterLinkMatches.filter((tag) =>
        /\baria-current=(["'])location\1/i.test(tag)
      );
      if (currentChapterLinks.length !== 1) {
        errors.push(
          `${rel}: Expected exactly 1 [data-wiki-chapter-link] with aria-current="location", found ${currentChapterLinks.length}`
        );
      }
    }
  }

  if (googleLockPageCount < 34) {
    errors.push(`Expected >= 34 built sideloading/google-lock/index.html pages, found ${googleLockPageCount}`);
  }

  return htmlFiles.length;
}

auditTokens();
checkWikiSearchStyles();
checkGoogleLockChecklistStyles();
checkDevModeHudStyles();
checkHeadingWrappingStyles();
checkForcedColorsStyles();
checkScopedThemeSelectors();
checkInfiniteAnimations();
checkHeaderHeightFeedbackLoop();
const htmlCount = auditHtmlFiles();

if (errors.length > 0) {
  console.error(`\n[check-a11y] FAILED with ${errors.length} issue(s):\n`);
  for (const err of errors.slice(0, 50)) console.error(`  - ${err}`);
  if (errors.length > 50) console.error(`  ... and ${errors.length - 50} more.`);
  process.exit(1);
}

console.log(`[check-a11y] PASSED: ${htmlCount} built HTML pages + Light/Dark (AA) & A11y Solar Light/Dark (AAA >= 7:1) contrast tokens + ARIA/semantic checks.`);
