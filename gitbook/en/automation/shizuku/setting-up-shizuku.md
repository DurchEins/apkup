---
description: Quick checklist to set up Shizuku for silent ApkUp updates via Wireless Debugging, USB ADB or Root, plus OEM battery quirks.
icon: bolt
---

# Setting up Shizuku (Quick Guide)

[Shizuku](https://shizuku.rikka.app) lets **ApkUp** install updates silently in the background **without Root** — no more tapping "Install" and "Update" on 20 consecutive popups.

This page is the **quick setup checklist**. For the technical architecture, dual-path pipeline, and detailed FAQs, see the full [Shizuku & Background Installation](background-installation.md) guide.

## Why use Shizuku with ApkUp?

<table data-view="cards">
  <thead>
    <tr>
      <th></th>
      <th></th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>One-tap batch updates</strong></td>
      <td>Update all apps with a single tap on <em>Update All</em>.</td>
    </tr>
    <tr>
      <td><strong>Silent background installs</strong></td>
      <td>Scheduled background checks can install updates automatically while your screen is off.</td>
    </tr>
    <tr>
      <td><strong>Seamless <code>.apkm</code> / split bundles</strong></td>
      <td>Multi-part app bundles install cleanly in one session.</td>
    </tr>
    <tr>
      <td><strong>Play Store attribution</strong></td>
      <td>Preserves Play Store installer metadata (<code>com.android.vending</code>) so Play Protect and app checks work normally.</td>
    </tr>
  </tbody>
</table>

## Choose your start method

{% tabs %}
{% tab title="Wireless Debugging (Android 11+, no PC)" %}
{% stepper %}
{% step %}
### Install Shizuku

Install **Shizuku** from Google Play, F-Droid, or [GitHub Releases](https://github.com/RikkaApps/Shizuku/releases).
{% endstep %}

{% step %}
### Enable Developer Options

Open **Android Settings ➔ About Phone** ➔ tap **Build Number** 7 times.
{% endstep %}

{% step %}
### Connect to Wi-Fi

Connect your phone to Wi-Fi.
{% endstep %}

{% step %}
### Pair via Wireless Debugging

Open **Shizuku**:

* Under *Start via Wireless Debugging*, tap **Pairing**.
* Tap **Developer Options** in the prompt.
* Enable **Wireless Debugging**, tap its title to open its submenu, and tap **Pair device with pairing code**.
* Enter the 6-digit code in the Shizuku notification prompt.
{% endstep %}

{% step %}
### Start

Return to Shizuku and tap **Start**.
{% endstep %}
{% endstepper %}

{% hint style="success" %}
You only pair once. After a phone reboot, simply open Shizuku and tap **Start** (takes ~3 seconds).
{% endhint %}
{% endtab %}

{% tab title="PC / Mac (USB ADB)" %}
For Android 10 or if Wireless Debugging is unavailable:

{% stepper %}
{% step %}
### Enable USB Debugging

Enable **USB Debugging** in **Developer Options** and connect via USB.
{% endstep %}

{% step %}
### Run the start command

Run the command shown inside Shizuku:

```bash
adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh
```
{% endstep %}
{% endstepper %}
{% endtab %}

{% tab title="Rooted devices" %}
If your device uses Magisk, KernelSU, or APatch:

1. Open **Shizuku** ➔ tap **Start (for rooted devices)** and grant superuser permission.

{% hint style="info" %}
Alternatively, ApkUp also supports its own optional **Root Installer (`su`)** under **Setup ➔ Installation & Automation** — see [How does the optional Root Installer (su) work alongside Shizuku?](background-installation.md#how-does-the-optional-root-installer-su-work-alongside-shizuku)
{% endhint %}
{% endtab %}
{% endtabs %}

## Connect Shizuku in ApkUp

{% stepper %}
{% step %}
### Open the installation settings

Open **ApkUp ➔ Setup ➔ Installation & Automation**.
{% endstep %}

{% step %}
### Enable Shizuku

Enable **Use Shizuku for background installations**.
{% endstep %}

{% step %}
### Grant the permission

Tap **Allow all the time** in the Shizuku permission prompt.
{% endstep %}

{% step %}
### Disable battery restrictions

In **Setup ➔ System & Permissions**, set **Battery Optimization** for both **ApkUp** and **Shizuku** to **Unrestricted** so background updates aren't killed.

When all system permissions are granted, the permissions card collapses automatically to "All granted" — tap it anytime to inspect.
{% endstep %}
{% endstepper %}

## Device-specific battery & OEM quirks

{% tabs %}
{% tab title="Xiaomi / Redmi / POCO" %}
MIUI & HyperOS:

* Enable both *USB Debugging* **and** **USB Debugging (Security Settings)** in Developer Options.
* If the Shizuku pairing code input doesn't expand in the notification, switch **Notification shade** style from *MIUI* to **Android** temporarily.
{% endtab %}

{% tab title="Samsung" %}
One UI:

* Set Battery to **Unrestricted** for both **Shizuku** and **ApkUp** under **Settings ➔ Apps**.
{% endtab %}

{% tab title="OnePlus / OPPO / Realme" %}
ColorOS / OxygenOS:

* Disable *Auto-freeze* / *Background execution limits* for both **Shizuku** and **ApkUp**.
{% endtab %}
{% endtabs %}

## Next steps

<table data-view="cards">
  <thead>
    <tr>
      <th></th>
      <th></th>
      <th data-hidden data-card-target data-type="content-ref"></th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>Shizuku & Background Installation</strong></td>
      <td>Architecture, status check, FAQ and Root fallback.</td>
      <td><a href="background-installation.md">background-installation.md</a></td>
    </tr>
    <tr>
      <td><strong>Apps, Filters, Rollbacks & Backup</strong></td>
      <td>Presets, background checks and backups.</td>
      <td><a href="../manage/app-management-and-backup.md">app-management-and-backup.md</a></td>
    </tr>
  </tbody>
</table>
