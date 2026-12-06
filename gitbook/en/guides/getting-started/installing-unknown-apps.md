---
description: Install ApkUp outside the Play Store with Android's Install unknown apps permission, or use Shizuku, ADB and Root for power-user installs.
icon: download
---

# Installing Unknown Apps

Android allows installing apps outside the Google Play Store (**sideloading**). This guide covers Android's classic **"Install unknown apps"** permission as well as power-user installation via **Shizuku**, **ADB**, and **Root (su)**.

{% hint style="info" %}
Looking for help with Google's 2026/2027 24-hour Developer Options cooldown? See [Google's 24h Lock & Keep Android Open](google-24h-lock.md).
{% endhint %}

<a href="https://durcheins.github.io/apkup/downloads/" class="button primary">ApkUp Downloads</a> <a href="https://github.com/DurchEins/apkup/releases/latest" class="button secondary">GitHub Releases</a>

## Standard Android Installation

On standard Android 10–17 devices, use Android's "Install unknown apps" permission.

{% stepper %}
{% step %}
### Download the APK

Download the latest signed APK from [ApkUp Downloads](https://durcheins.github.io/apkup/downloads/) or [GitHub Releases](https://github.com/DurchEins/apkup/releases/latest).
{% endstep %}

{% step %}
### Open the file

Tap the downloaded APK file in your browser or file manager.
{% endstep %}

{% step %}
### Allow the source if prompted

If Android shows *"For your security, your phone currently isn't allowed to install unknown apps from this source"*:

- Tap **Settings** in the prompt.
- Toggle **Allow from this source** ON.
- Return and tap **Install**.
{% endstep %}

{% step %}
### Grant the permission to ApkUp itself

Once ApkUp is installed: the first time you update an app inside ApkUp (without Shizuku/Root), Android will ask you once to grant **Install unknown apps** to **ApkUp** itself.
{% endstep %}
{% endstepper %}

## Power-User Installation: Shizuku, ADB, or Root (su)

Because ADB and elevated installer sessions operate through Android's developer package installer pipeline, power users can streamline or automate installations:

{% tabs %}
{% tab title="Shizuku" %}
**Shizuku inside ApkUp (No Root, Android 11+):** When Shizuku is running via Wireless Debugging and enabled in ApkUp Setup, ApkUp executes package installations through an elevated `PackageInstaller` session in the background.
{% endtab %}

{% tab title="ADB" %}
**Direct ADB from PC:**

```bash
adb install -r ApkUp.apk
```
{% endtab %}

{% tab title="Root (su)" %}
**Root (`su`):** Devices with Magisk, KernelSU, or APatch install updates directly via root package manager calls without consumer installer prompts.
{% endtab %}
{% endtabs %}

## Related Guides

- [Dedicated Unknown Apps Page](https://durcheins.github.io/apkup/sideloading/)
- [Google's 24h Lock & Keep Android Open](google-24h-lock.md)
- [Setting up Shizuku (Quick Guide)](https://app.gitbook.com/s/yBW270nSEDBpIeQBPAuO/shizuku/setting-up-shizuku)
- [SHA-256 Checksums & APK Signature Verification](../security/sha256-signature-verification.md)
