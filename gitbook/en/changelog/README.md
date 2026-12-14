---
description: Chronological release timeline, feature highlights, and patch notes for ApkUp from v1.26.0-Beta to v1.51.0.
icon: clock-rotate-left
layout:
  width: wide
---

# Changelog

Complete release history for ApkUp (<code class="expression">space.vars.latest_version</code> · Build <code class="expression">space.vars.version_code</code>). Use the tag chips above each entry to filter by **Feature**, **Patch**, or **Major** releases.

{% updates format="full" %}
{% update date="2026-12-14" tags="feature" %}
## v1.51.0 (269) — Feature Update

**Auto-Detect Sources, Updates Menu & Split-APK Guard** — *Comfort & Stability*

### ✨ New

- **Auto-Detect Source Discovery** Instead of hunting down repository links by hand, simply tap Auto-Detect inside Source Settings ([#67](https://github.com/DurchEins/apkup/issues/67)). ApkUp searches GitHub, GitLab, Codeberg, and F-Droid indexes on demand, shows clear trust hints like stars and matching packages, and fills in the fields only after you pick a match.
- **Cleaner Updates Header and Restored App Menu** The top summary card now adapts cleanly across every language without awkward line breaks, removes duplicate labels, and places Install All consistently in the bottom-right corner ([#65](https://github.com/DurchEins/apkup/issues/65)). At the same time, every update card brings back the full app menu so you can open an app, open App Info, or adjust its source directly from Updates while tapping the card opens the details ([#66](https://github.com/DurchEins/apkup/issues/66)).

### 🛠️ Fixed

- **Split-APK Verification and Jump to Error Fixed on Android 16 and 17** Large app bundles with language or feature splits from APKMirror — such as Google Play Store and Google Play Services — now install reliably instead of being rejected as invalid archives ([#72](https://github.com/DurchEins/apkup/issues/72)). Tapping Jump to Error also reliably scrolls to the failed item or opens the full failure details with retry options.
- **Reliable Custom Download Folders** Choosing your own download folder now verifies persistent write permissions properly on Android 16, Android 17, and HyperOS ([#81](https://github.com/DurchEins/apkup/issues/81)). If Android ever revokes folder access and ApkUp falls back to the standard Downloads folder, you receive a clear notice instead of a silent fallback.

### ⚡ Improved

- **Exact App Origins and Transparent Imports** Each app's original install source remains preserved across later updates so filters always add up accurately and apps stop disappearing into wrong buckets ([#42](https://github.com/DurchEins/apkup/issues/42)). When importing ObtainX backups or starred repositories, ApkUp now reports clearly which items were imported, matched as duplicates, or skipped and why ([#41](https://github.com/DurchEins/apkup/issues/41)).
- **Faster Checks and Clearer Installer Recovery** Update checks across Google Play, F-Droid, and APKMirror run noticeably smoother, while rollbacks, download cancellations, and root checks no longer stall the screen. Downgrades are separated cleanly from signature conflicts, and auto-update notifications provide working retry actions plus clear guidance for Android 13 restricted settings.
- **General Improvements** Updated Spanish and Swedish translations, stronger keyboard and screen-reader accessibility on the companion website, and ongoing stability and security refinements. Join our official subreddit [r/ApkUp](https://www.reddit.com/r/ApkUp/) for questions, feedback, and discussions!
- <sub>**Quick Side Note** Split APKs used to play hide-and-seek with Android's package checker — now ApkUp brings a flashlight, a proper seal check, and a direct shortcut to the error details.</sub>
{% endupdate %}

{% update date="2026-12-11" tags="patch" %}
## v1.50.2 (268) — Patch & Fix

### Shizuku Fix & Security Hardening

- **Improved Shizuku Installer Compatibility** A community fix by [@Voya9e](https://github.com/Voya9e) resolves a command flag issue during background Shizuku installations for smoother, more reliable updates.
- **Stronger Bundle and Rollback Backup Verification** Downloaded app bundles are checksum-verified before extraction, local rollback backups now record per-file hashes, and malformed split archives are rejected strictly.

### General Improvements

- **General Improvements** Tighter staging cache and decompression limits, expanded permission documentation in the privacy policy, and stability refinements. Join the conversation at [r/ApkUp](https://www.reddit.com/r/ApkUp/) — I look forward to lively discussions and exchanging ideas with you!
- **Quick Side Note** Even our integrity checks now wear a seatbelt — because two SHA-256 knots always hold better than one.
{% endupdate %}

{% update date="2026-12-07" tags="patch" %}
## v1.50.1 (267) — Patch & Fix

### Direct App Launch via App Link

- **Direct App Launch** Opening the bare ApkUp app link (`https://durcheins.github.io/apkup/open/`) without extra parameters now launches ApkUp cleanly instead of showing an error message.

### Cleaner In-App Update Dialog

- **Cleaner Update Dialog** The self-update dialog now uses a wider layout and filters out redundant release-note boilerplate for better readability.

### General Improvements

- **General Improvements** Updated community links to [r/ApkUp](https://www.reddit.com/r/ApkUp/) along with minor fixes and polish.
{% endupdate %}

{% update date="2026-12-07" tags="feature" %}
## v1.50.0 (266) — Feature Update

**34 Languages, Source Badges & App Links** — *Reach & Control*

### 34 Languages & Searchable Picker

- **34 Languages Including All European Locales** ApkUp now speaks every European language alongside Japanese and Simplified Chinese. The new searchable language picker in Setup displays each language in its native name with a localized subtitle and switches immediately (with Android 13+ `LocaleManager` integration).

### Smarter Origin Tracking, Source Badges & ObtainX

- **Tappable Source Badges in Apps and Updates** Tapping a source badge on any app or update card now jumps straight to its matching destination, such as the linked repository page, F-Droid manager, APKMirror settings, or Play Store.
- **Preserved App Origin and Exact Filters** ApkUp remembers an app's original install source across updates, separates later update sources cleanly, and improves accuracy for source sorting and recent update counts.
- **Enhanced ObtainX and Starred Repository Imports** Latest ObtainX v2 (`schemaVersion: 2`) backup exports are recognized reliably, Merge and Replace previews show clear breakdowns, and starred repository imports detect even more Android projects automatically.

### Direct App Links

- **Direct App Links for ApkUp** Verified web links (`https://durcheins.github.io/apkup/open/`) and supported links pointing to ApkUp now open straight inside the app and display a clear confirmation dialog before adding new sources or apps.
- **New Reddit Community [r/ApkUp](https://www.reddit.com/r/ApkUp/)** Our official subreddit for questions, tips, release discussions, and feedback is now linked in Support — drop by anytime, I look forward to lively discussions and exchanging ideas with you!

### General Improvements

- **General Improvements** Organized the companion website footer cleanly, hardened external link handling, and applied stability refinements across the app.
- **Quick Side Note** After learning thirty-four languages in one sprint, the translation parser now dreams fluently in Icelandic and Maltese, while the new App Links catch every shortcut without needing a GPS.
{% endupdate %}

{% update date="2026-12-02" tags="feature" %}
## v1.49.0 (263) — Feature Update

**Granular Source Filters, ObtainX & Starred Import** — *Control & Discovery*

### Precision Filtering & Source Overrides

- **Granular Source and Status Dropdowns in Apps** Compact filter pills let you narrow your app list down to individual sources such as GitHub, GitLab, Codeberg, F-Droid, IzzyOnDroid, Google Play, APKMirror, Manufacturer Stores, or Other. Tapping a group name selects all sub-sources at once, alongside an always-available Reset Filters button.
- **True Source Badges & One-Tap Correction** App cards now highlight their detected update source rather than generic sideload labels, and tapping the source badge inside the details sheet lets you override or adjust the displayed source anytime.

### Consolidated Setup, 3-Tab Hub, ObtainX & Starred Import

- **Streamlined Setup & 3-Tab Backup Hub** Setup brings automation and install mode with three quick presets (Manual, Balanced, Full Auto), source priority with live status, and hidden apps plus skipped versions into three clean rows. The shared hub combines file and starred imports, exports, rollback backups, and diagnostics cleanly in three compact tabs, with one-step auto-import for ApkUp, Obtainium, ObtainX, and App Watcher files plus Merge or Replace choices.
- **Import Starred Repositories from GitHub, GitLab & Codeberg** Turn your starred repositories into linked apps or watchlist entries using an existing token or just a public username. Multi-stage package discovery pairs with a curated starter catalog of over 180 popular apps to detect matching Android package IDs even before an app is installed.

### Live Quotas, Smarter F-Droid Sheet & Browser Tracking

- **Live API Quota, Direct Source Status & Automatic Fallbacks** Token sheets and Setup cards now display remaining API requests with live reset countdowns, source health sits right inside the combined source row, and GitHub automatically falls back to lightweight web and feed checks when unauthenticated quotas run low.
- **Smart F-Droid Repository Suggestions** When matching apps such as NewPipe or microG are already installed, ApkUp suggests enabling their verified official repository in one tap, while keeping inactive extra project repositories neatly collapsed.
- **Seamless Browser Download Completion** Updates completed through an external browser or installer are tracked cleanly so notifications and pending update badges clear automatically once the new version arrives.

### General Improvements

- **General Improvements** Clearer wording across all nine languages (such as To watch instead of Watchlist) and a new eye-plus icon for watching apps, cleaner two-line changelog bullets, tidier details sheets for watched apps, continuously shimmering release badges, tighter security checks for imports and links, along with several bug fixes and overall stability improvements.
- **Quick Side Note** No apps or settings were harmed during the move into the new backup hub, a few pesky bugs were politely traded for fresh coffee – and if the little eye in the Apps tab winks at you every couple of minutes, it's definitely not lack of sleep.
{% endupdate %}

{% update date="2026-11-30" tags="feature" %}
## v1.48.0 (245) — Feature Update

**Direct App Uninstall & Guided Setup** — *Usability & Transparency*

### Direct App Uninstall & Cleaner Cards

- **Uninstall Apps Directly from Updates and Apps** Regular user apps can now be uninstalled directly from any update card, from both detail sheets in Updates and Apps, or in sequence via multi-select without hunting through Android system settings. Uninstalled apps disappear immediately from the updates list, badge count, and widget.
- **Cleaner Cards & Compact Details** Removed the inline launch button from app cards so version and source badges have full room again, and condensed update detail actions into three tidy rows.

### Dark Default & 3-Step Setup Wizard

- **Dark First Launch & Guided Onboarding** ApkUp now starts in dark mode by default and walks new users through a connected three-step setup for appearance (with instant live Standard and Accessible previews), update sources, and optional permissions.

### In-App Open-Source Licenses & Documentation

- **Searchable Open-Source Licenses** Tapping the subtle footer link in About opens an offline, searchable list of all packaged libraries alongside the full GPL-3.0 license and APKUpdater attribution. Website and wiki also gain a unified Technical Overview menu plus a dedicated Licensing & Third-Party Notices guide.

### General Improvements

- **General Improvements** UI refinements, updated translations, and under-the-hood stability improvements.
{% endupdate %}

{% update date="2026-11-26" tags="feature" %}
## v1.47.0 (239) — Feature Update

**Accessible Mode & WCAG 2.2** — *Accessibility*

### WCAG 2.2 Accessible Mode & Solar Theme

- **Accessible Mode & High-Contrast Theme** A completely tailored, accessible interface can now be enabled during initial setup or anytime in Settings.
  - **First Launch & Settings** Fixed non-overlapping bottom bar, larger typography, disabled animations with haptic feedback preserved, and clear visual separation.
  - **High-Contrast Solar Theme (Auto / Light / Dark)** Automatically follows sunrise and sunset or stays permanently light or dark, with solar transition times adjustable in 15-minute steps.
  - **Clearer Reading & One-Tap Controls** Single-column lists in Apps and Updates with multi-line filter chips, labeled scroll buttons, larger touch targets, a direct Select button on every update card, and cleaner dialogs for hidden apps, skipped updates, and changelog.
- **Website & Accessibility Statement** The project website now includes a nine-language accessibility statement alongside a high-contrast three-way theme switcher.

### Home Screen Widget, Backup Limits & Update Safety

- **Home Screen Widget (Preview) & Backup Limits** Added a home screen widget (Preview) for available updates, configurable storage and retention limits for automatic rollback backups, update history export, and extra confirmation prompts before batch updates.
- **Pre-Download Hash Hint** When a source does not provide a checksum before downloading, tapping the subtle shield icon next to the target version explains that Android still verifies the app signature on install.

### Setup, Sources & Support

- **Cleaner Setup Menu & Direct Battery Prompt** Redundant layout and view toggles as well as the live preview were removed from Settings, Dynamic Color is more compact in standard mode, F-Droid and IzzyOnDroid repositories are clearly labeled, and battery exemption opens the direct system dialog.
- **Support & About Version Copy** Inside the app, tapping the version in About copies full build details and GitHub Sponsors joins the support options.

### General Improvements

- **General Improvements** Fixed minor visual issues, refined download security checks, and improved overall stability.
{% endupdate %}

{% update date="2026-11-22" tags="feature" %}
## v1.46.0 (231) — Feature Update

**Configurable Rollback Backups** — *Safety Net*

- **Upgraded Google Play Engine** Direct on-device Play Store integration without an external dispenser server for stronger privacy alongside faster, more reliable update checks and downloads.
- **Configurable Rollback Backups** ApkUp can now keep safety copies of installed apps before updating. In the Setup tab, choose your preferred storage cap up to two gigabytes, set how long backups are kept from seven to thirty days or forever, view live storage usage, and clear backups with one tap.
- **Polished Setup Experience** Refined card framing, cleaner spacing, and better organized options make managing rollback backups and update preferences easier to scan.
- **General Improvements** UI polish, refreshed store metadata, and under-the-hood stability and maintenance updates.
{% endupdate %}

{% update date="2026-11-22" tags="patch" %}
## v1.45.2 (227) — Patch & Fix

- **Updated Store & Browser Engines** Improved compatibility with Google Play Store, APKMirror, and the built-in in-app browser for reliable update checks and downloads.
- **Refreshed Core & Stronger Security** Updated core platform and security libraries keep network requests and data handling even more resilient.
- **General Improvements** Modernized app foundation for smoother performance along with under-the-hood stability and maintenance updates.
{% endupdate %}

{% update date="2026-11-21" tags="patch" %}
## v1.45.1 (223) — Patch & Fix

- **New ApkUp Website & Web Wiki** ApkUp now has a dedicated website at [durcheins.github.io/apkup](https://durcheins.github.io/apkup/) with feature overviews, downloads, and guides; the Help button in Settings links straight to the new Web Wiki.
- **Support & Rate ApkUp** The [About](apkup://support) section now gathers [project support options](apkup://support) alongside quick star and review links for GitHub, GitLab, and supported app stores.
- **Expressive Interactions & Detail Polish** Live install step indicators, a floating batch action dock, hold-to-peek app details with tap-to-copy signer fingerprints, and adaptive side-pane details on wider screens.
- **Seamless In-App Browsing** External links, repository pages, guides, and browser fallbacks now open seamlessly right inside ApkUp without throwing you out into a separate browser window.
- **Security & Reliability** Stronger pre-uninstall checks for Root rollbacks and split APKs, cleaner diagnostic log redaction, and protection against malformed filter patterns.
- **General Improvements** Fixed pull-to-refresh overlap on the Updates tab, more accurate Shizuku status badges on resume, and minor wording and stability refinements across all nine languages.
{% endupdate %}

{% update date="2026-11-19" tags="feature" %}
## v1.45.0 (211) — Feature Update

**Beta Channel & M3 Expressive** — *+ Updated Wiki*

- **Material 3 Expressive Look & Off-White** Unified Amber theme across dark mode and a softer off-white light mode, plus an optional Dynamic Color (Material You) toggle in appearance settings.
- **Expressive Progress & Actions** Wavy progress indicators for scans and downloads, a split-button for Install all with quick actions, and refined cards and dialogs.
- **Adaptive Navigation & Accessibility** Automatic navigation rail on wider screens and tablets, plus full reduced-motion support when system animations are disabled.
- **Opt-in Beta Channel for ApkUp Updates** You can now opt into ApkUp Beta updates directly in settings to test upcoming pre-release builds early inside the app.
- **Reorganized Help Wiki & Direct Error Links** The entire English Help Wiki has been restructured and expanded, and all error help buttons now jump straight to the matching troubleshooting section.
- **General Improvements** Harmonized status and notice badges, cleaner top bars without duplicate history buttons, and overall visual, localization, and usability polish.
{% endupdate %}

{% update date="2026-11-16" tags="feature" %}
## v1.44.0 (203) — Feature Update

**Source Priority, Pre-Releases & Rollback** — *+ Time Window & Checks*

- **Source Priority & App Pinning** Reorder update sources in settings by holding and dragging, and pin individual apps to a preferred source with automatic fallback.
- **Pre-Release Channels & Time Window** Pick individual pre-release channels (Beta, RC, Alpha, or Nightly) globally or per app, and configure quiet hours or active windows for background updates.
- **Automatic Rollback Backups** Optionally back up the currently installed app before updating for quick rollbacks from Update History (in-place with Root, guided two-step flow without Root) or APK export.
- **Compatibility Guard & Reliable APK Export** Checks minimum Android version and CPU architecture before installing to prevent retry loops, while saving APKs locally now works even when the installed app uses a different signing key.
- **Watchlist Seen State, App Watcher & Source Health** Track seen versions for watched apps, import lists from App Watcher, inspect source health and cooldowns in Setup, and see distinct F-Droid icons in a compact scan tray.
- **General Improvements** Full settings backup coverage for all new options, atomic downloads, and overall speed, stability, and usability polish.
{% endupdate %}

{% update date="2026-11-14" tags="feature" %}
## v1.43.1 (193) — Feature Update

**Codeberg, F-Droid & Multi-Select** — *+ Watchlist & Save APK*

- **Instant Search & Flexible Sorting** Both main tabs now let you search instantly and sort by name, source, release date, or last updated time.
- **Multi-Select & Smooth Scroll Headers** Long-press to select and install multiple updates at once while top banners and filter chips glide smoothly out of the way.
- **Codeberg, Forgejo & F-Droid Sources** Check for updates from Codeberg, self-hosted Forgejo instances, and built-in or custom F-Droid repositories with smart open-source preference.
- **Faster & Lighter Update Checks** F-Droid sources now fetch only small incremental changes when available, and GitHub checks batch multiple apps together when a token is configured.
- **Watchlist, Save APKs & Update History** Track uninstalled apps you want to follow, save installers directly to your chosen folder, and review recent updates in your history.
- **Stronger Safety & Cleaner Setup** Smart signature checks prevent incompatible downloads, an optional Root mode assists without Shizuku, and granted system permissions tuck neatly away.
- **General Improvements** Streamlined source dialogs with automatic Cloudflare support, crisp checkmarks on success notices, shareable diagnostic logs, and overall speed and stability polish.
{% endupdate %}

{% update date="2026-11-09" tags="patch" %}
## v1.41.25-Beta (180) — Patch & Fix

- **Compact Source Search** Space-saving source icons with clear status indicators and an expanding scanning view.
- **Intelligent Navigation & Gestures** Reliable back navigation without backstack loops and fluid swipe-to-minimize.
- **Faster Setup & Permissions** Direct shortcuts for system permissions and effortless background battery settings.
- **More Reliable Updates** Accurate detection of test releases, seamless split package handling, and a refreshed app icon.
- **General Bug Fixes** Multiple under-the-hood bug fixes, smoother transitions, and improved app stability.
{% endupdate %}

{% update date="2026-11-09" tags="feature" %}
## v1.41.18-Beta (173) — Feature Update

**M3 Expressive Design & New Home** — *+ Split Switches*

- **New App Home** Clean separation between user and system apps with counters, instant list and grid view toggling, and alphabetical A–Z sticky sections.
- **M3 Expressive Design** Fresh color scheme with Warm Amber and Slate in Dark Mode and Titanium Monochrome in Light Mode, featuring floating navigation and borderless cards.
- **Native APKMirror Direct Downloads** APKMirror updates download directly inside the app with automatic security challenge resolution and without opening an external browser.
- **Split Quick Settings** Core features like APKMirror, Shizuku, schedule intervals, GitHub/GitLab, and Wi-Fi downloads can now be toggled directly via switch or tapped for detailed settings.
- **Autonomous Shizuku Updates** Discovered updates can be installed completely silently in the background with customizable rules for battery and Wi-Fi.
- **Wi-Fi Download Options** Dedicated bottom sheet for network constraints, periodic background check conditions, and charging-only downloads.
- **Streamlined Advanced Settings** App management with clear navigation for hidden apps and skipped versions, system permissions, and backup tools consolidated into a single collapsible section.
- **Hardware-Backed Encryption** API tokens and app preferences are securely protected using Android Keystore encryption directly on your device.
- **General Improvements** Stutter-free scrolling, smoother animations, refined touch gestures, and comprehensive stability enhancements.
{% endupdate %}

{% update date="2026-11-05" tags="patch" %}
## v1.40.1-Beta (153) — Patch & Fix

- **Extended Obtainium Support** Harmonized detection and mapping of multi-tier GitLab repository paths.
- **General Improvements** Internal code cleanup and hardening to improve overall stability, alongside removing obsolete configurations.
{% endupdate %}

{% update date="2026-11-05" tags="feature" %}
## v1.40.0-Beta (152) — Feature Update

**F-Droid Index V2** — *+ Obtainium Sync*

- **F-Droid Index V2 Support** The IzzyOnDroid repository now utilizes the modern F-Droid Index V2 standard. Thanks to lightweight diff indexes and smart caching, updates are detected swiftly with minimal data usage.
- **Obtainium Backup & Export** Seamlessly import app configurations from Obtainium and export your custom ApkUp setup back into Obtainium format.
- **General Improvements** Enhanced recognition of self-hosted GitLab sources and improved download reliability.
{% endupdate %}

{% update date="2026-11-04" tags="patch" %}
## v1.39.6-Beta (151) — Patch & Fix

- **Monthly Changelog Redesign** The update history is now organized into real release months with colored version badges and visual highlight banners for feature updates.
- **English Help Wiki** All error assistance buttons now link directly to the new step-by-step guides in the official English wiki.
- **General Improvements** Bug fixes and visual polish.
{% endupdate %}

{% update date="2026-10-29" tags="patch" %}
## v1.39.5-Beta (150) — Patch & Fix

- **Clear Release Notes** All changelog entries rewritten in clear, everyday language without technical jargon or formatting symbols.
- **General Improvements** Minor typographic and alignment corrections.
{% endupdate %}

{% update date="2026-10-28" tags="patch" %}
## v1.39.4-Beta (149) — Patch & Fix

- **Unified Open Source Licensing** Standardized all in-app license references to GPL-3.0 across all languages.
- **Always Readable Version Numbers** Version strings now automatically adjust their font size to prevent truncation.
- **General Improvements** Core dependency updates and improved notification delivery on Android 16.
{% endupdate %}

{% update date="2026-10-26" tags="feature" %}
## v1.39.0-Beta (145) — Feature Update

**24h Download Cache** — *+ Instant Installation*

- **Downloads Cached for 24 Hours** Downloaded APK packages remain available for 24 hours. Tapping install resumes immediately without re-downloading.
- **Instant Check Feedback** Tapping Check for updates in the About section provides smooth animated feedback and shows a green checkmark when current.
- **Floating Notice Pills** Compact status notifications float above the bottom navigation bar without obscuring navigation buttons.
- **Clean Settings** Advanced settings are collapsed by default with smooth expand animations.
- **General Improvements** Performance optimizations and bug fixes.
{% endupdate %}

{% update date="2026-10-25" tags="feature" %}
## v1.38.0-Beta (143) — Feature Update

**Seamless Install Resume** — *+ Smart Retry*

- **Instant Resume After Dismissal** Closing or canceling an install dialog no longer blocks the queue, allowing instant resumption.
- **Direct Error Guidance** Source errors link directly to step-by-step troubleshooting articles in the help wiki.
- **General Improvements** Reliable package identification and enhanced install queue stability.
{% endupdate %}

{% update date="2026-10-25" tags="feature" %}
## v1.32.0-Beta (138) — Feature Update

**Direct APKMirror Downloads** — *+ Auto Extraction*

- **Direct APKMirror Downloads** Download APKMirror updates directly within ApkUp with automatic bundle extraction.
- **Active Download Queue** Monitor active downloads with individual cancellation support.
- **Token Verification** Verify GitHub and GitLab access tokens with a single tap before saving.
- **General Improvements** New Wi-Fi only data saver mode and improved background check scheduling.
{% endupdate %}

{% update date="2026-10-19" tags="feature" %}
## v1.31.0-Beta (135) — Feature Update

**Floating Material 3 Dock** — *+ 7 New Languages*

- **Floating Navigation Bar** Modern rounded dock at the bottom of the screen with smooth transitions and clear counter badges.
- **7 New Languages** Added full localizations for Spanish, French, Portuguese, Italian, Russian, Japanese, and Chinese.
- **Dynamic Source Filters** Filter updates and installed apps by individual repository source.
- **General Improvements** Faster tab navigation and smoother list scrolling.
{% endupdate %}

{% update date="2026-10-18" tags="feature" %}
## v1.30.0-Beta (130) — Feature Update

**GitHub, GitLab & IzzyOnDroid** — *+ Auto-Updater*

- **GitHub, GitLab & IzzyOnDroid Support** Direct repository binding with automatic matching of device CPU architectures.
- **Integrated Self-Updater** Check for and install new ApkUp releases directly from GitHub.
- **General Improvements** Pre-install certificate verification to protect against mismatched signatures.
{% endupdate %}

{% update date="2026-10-18" tags="feature" %}
## v1.27.0-Beta (127) — Feature Update

**In-App Changelog** — *+ Play Store Pipeline*

- **In-App Changelog** Automatically display release highlights and patch notes after an update.
- **Enhanced Play Store Installation** Split APK downloads from Google Play are merged and installed seamlessly.
- **General Improvements** Concurrent download handling for multiple pending updates.
{% endupdate %}

{% update date="2026-10-17" tags="feature" %}
## v1.26.0-Beta (126) — Feature Update

**Material You Redesign** — *+ Android 16*

- **Material You Interface** Dynamic color support for Android 14 through Android 16.
- **Background Installs via Shizuku & Root** Install updates automatically and silently without prompts.
- **Backup & Restore** Export and import all settings, ignore lists, and repository bindings to JSON.
- **General Improvements** Architecture modernization across all core modules.
{% endupdate %}
{% endupdates %}
