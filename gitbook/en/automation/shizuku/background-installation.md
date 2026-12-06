---
description: Why Android prompts on every update, how Shizuku enables one-tap silent installs without Root, and how the optional Root (su) fallback works.
icon: bolt
layout:
  width: wide
---

# Shizuku & Background Installation

This document explains how to set up and how **Shizuku** and the background installation service work in ApkUp — explained in plain, everyday language first, followed by a deep-dive FAQ and the optional **Root (`su`)** fallback.

{% hint style="info" %}
**New to Shizuku?** Jump straight to the dedicated beginner checklist: [Setting up Shizuku (Quick Guide)](setting-up-shizuku.md).
{% endhint %}

## Install Fallback Chain

Under **Setup → Automation & Installation**, ApkUp supports a three-tier installation chain and automatically degrades cleanly when a higher-privilege service is unavailable:

```mermaid
flowchart LR
    A["App Update Ready"] --> B{"Shizuku enabled<br/>& running?"}
    B -- Yes --> C["Shizuku Binder IPC<br/>Silent PM Shell Install (-i)"]
    B -- No / Stopped --> D{"Root (su)<br/>enabled?"}
    D -- Yes --> E["RootInstaller (su)<br/>pm install-create + Signature Check"]
    D -- No / Denied --> F["Standard SessionInstaller<br/>Android Confirmation Prompt"]
```

{% include "../.gitbook/includes/shizuku-prereq.md" %}

## 1. User Guide

### 1.1 Why does Android normally ask for confirmation on every update?

For security reasons, Android does not allow regular apps to silently install other apps in the background. If you start 10 updates in an app without special system permissions, Android pops up a confirmation dialog **10 times in a row** (*"Do you want to update this app? [Cancel] [Update]"*). You have to tap every single dialog manually.

### 1.2 What is Shizuku and how does it benefit me?

**[Shizuku](https://shizuku.rikka.app/)** is a free, open-source companion app for Android. It uses an official built-in Android system feature (*Wireless Debugging*) to grant trusted apps like **ApkUp** the exact same installation privileges that normally only the pre-installed Google Play Store has.

{% columns %}
{% column %}
### Without Shizuku (Standard)

- Every update prompts you manually via Android's confirmation dialog.
- Batch **"Update All"** downloads updates in the background and waits for your tap per app.
- Zero extra companion app required.
{% endcolumn %}

{% column %}
### With Shizuku (Silent Background)

- **One tap on "Update All" is enough:** All available updates download and **install completely automatically in the background** without confirmation popups.
- **No Root required:** Your smartphone stays completely unmodified, keeping Play Integrity and banking apps intact.
{% endcolumn %}
{% endcolumns %}

### 1.3 Step-by-Step Guide: Setting up Shizuku without Root

On Android 11 and newer, you can set up Shizuku directly on your phone without a PC (see also the [official Shizuku user guide](https://shizuku.rikka.app/guide/setup/)):

{% stepper %}
{% step %}
### Download Shizuku

Install the official **Shizuku** app for free from the [Google Play Store](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api) or via [GitHub](https://github.com/RikkaApps/Shizuku/releases).
{% endstep %}

{% step %}
### Enable Developer Options

Open **Android Settings → About phone** and tap **Build number** at the bottom **7 times quickly in a row** until you see *"You are now a developer!"*.
{% endstep %}

{% step %}
### Pair Wireless Debugging (one-time setup)

1. Connect your phone to a Wi-Fi network.
2. Open the **Shizuku app** and tap **Pairing** under *Start via Wireless debugging*.
3. Tap **Developer options**.
4. Scroll down to **Wireless debugging**, toggle it on, and tap directly on the text *Wireless debugging* to open its sub-menu.
5. Select **Pair device with pairing code** and enter the displayed 6-digit code into the Shizuku notification at the top of your screen.
{% endstep %}

{% step %}
### Start Shizuku

Go back to the Shizuku app and tap **Start**. After 2–3 seconds, Shizuku shows *"Shizuku is running"* at the top. *(After that, you can even turn Wi-Fi off again — Shizuku stays running.)*
{% endstep %}
{% endstepper %}

### 1.4 Enabling Shizuku in ApkUp (The 3-Point Status Check)

Open **ApkUp** and navigate to **Setup → Automation & Installation → Installation** (or tap the Shizuku setup option). There you will see a clear status indicator with three checkpoints:

| Status Checkpoint | Meaning | What to do if inactive? |
| :--- | :--- | :--- |
| **1. Shizuku installed** | Checks whether the Shizuku app is installed on your phone. | Install Shizuku from the [Google Play Store](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api). |
| **2. Service running (Binder)** | Checks whether Shizuku has been started in the background. | Open the Shizuku app and tap *Start*. |
| **3. Permission granted** | Checks whether ApkUp is allowed to access Shizuku. | Toggle the switch in ApkUp and tap *Allow all the time* in the popup. |

Once all three checkpoints light up green, all installations in ApkUp run completely silently and automatically.

### 1.5 What happens if my screen turns off or I leave the app?

Since version **v1.32**, ApkUp includes a dedicated background download service (*Foreground Download Service*):

- When you start a large update or tap **Update All**, you can immediately minimize ApkUp, use other apps, or lock your screen.
- In your notification shade, you can always see which app is currently downloading, complete with a percentage progress bar and a **Cancel** button.
- **With Shizuku:** Apps finish installing silently even while your screen is turned off.
- **Without Shizuku:** As soon as the background download finishes, ApkUp sends you a notification (*"Ready to install"*) that you simply tap once to confirm.

## 2. Optional Root Installer (`su`) Fallback

Starting with **v1.43.0+**, rooted devices (**Magisk**, **KernelSU**, or **APatch**) can optionally enable **Root Installer (`su`)** under **Setup → Automation & Installation**:

- **Smart Fallback or Standalone:** When both Shizuku and Root are enabled, ApkUp uses Shizuku first and seamlessly falls back to `su` if Shizuku was not restarted after a reboot. If Shizuku is disabled, ApkUp uses `su` directly for silent foreground and autonomous background updates (while excluding uninstalled Watchlist apps from unattended background installs).
- **Pre-Install Integrity Verification & Origin Preservation:** Before opening a `pm install-create` session, `RootInstaller` verifies all staged base and split APKs via `ApkIntegrityVerifier` (fail-closed) and preserves the existing installer package origin (`-i`).
- **Interactive Root Check Bottom Sheet:** Tapping the **Root Installer (`su`)** row opens the dedicated setup sheet where you can verify superuser availability live at any time. For security, importing a configuration backup resets `useRootInstaller` to `false` until you re-enable it on the device.
- **Completely Optional:** On non-rooted phones, keep this option turned off and continue using Shizuku or the normal Android installer.

{% include "../.gitbook/includes/signature-protection.md" %}

## 3. Frequently Asked Questions (FAQ) & Common Issues

<details>
<summary>3.1 Do I need Root access on my phone to use Shizuku?</summary>

**No.** Starting with Android 11, Shizuku works completely **without Root** using Android's built-in *Wireless Debugging* feature. However, if your device is rooted (e.g., via Magisk, KernelSU, or APatch), Shizuku can optionally be started directly via Root — which is even faster and requires no pairing code.
</details>

<details>
<summary>3.2 Will Shizuku void my warranty or break banking apps?</summary>

**No, your warranty remains 100% intact and all banking apps continue to work normally.** Because Shizuku neither unlocks the bootloader nor modifies system partitions (Root), Google's security checks (*Play Integrity / SafetyNet*) and Samsung Knox remain completely untouched.
</details>

<details>
<summary>3.3 Why do I have to restart Shizuku after rebooting my phone?</summary>

If your phone is not rooted, Android terminates all debugging services whenever the device is completely powered off or restarted for security reasons. You do **not** have to repeat the 6-digit pairing process — after rebooting, simply open the Shizuku app and tap **Start** once (about 3 seconds).
</details>

<details>
<summary>3.4 Issue: "Wireless debugging" is grayed out and cannot be turned on!</summary>

**Cause:** Android only allows enabling *Wireless debugging* while your smartphone is connected to a **Wi-Fi network**.

**Solution:** Connect your phone briefly to your home Wi-Fi (or a mobile hotspot) and start Shizuku. As soon as Shizuku says *"Shizuku is running"*, you can turn Wi-Fi off again — the service stays active.
</details>

<details>
<summary>3.5 Issue: Shizuku searches endlessly for the pairing service or the code input never appears!</summary>

This behavior occurs most frequently on smartphones from **Xiaomi (MIUI / HyperOS)**, **Oppo/Realme**, and **Samsung**:

1. **Notification Style (Xiaomi):** Go to **Android Settings → Notifications & Control center → Notification shade** and switch it from *MIUI* to **Android** (Classic). Otherwise, the text box for entering the pairing code inside the notification cannot be expanded.
2. **USB Debugging (Security settings):** On Xiaomi devices, open Developer options and enable **USB debugging (Security settings)** in addition to standard *USB debugging*.
3. **Notification Permission:** Make sure you have granted the Shizuku app permission to display notifications.
</details>

<details>
<summary>3.6 Issue: Shizuku stops by itself in the background after a while (Xiaomi, Samsung, OnePlus)!</summary>

If Shizuku stops after a few hours on its own, this is caused by aggressive OEM battery-saving policies or Android 12/13's *Phantom Process Killer*:

- **Solution 1 (Battery Optimization):** Long-press the **Shizuku** app icon → **App info → Battery** and select **Unrestricted**.
- **Solution 2 (Developer Options on Android 13+):** In Developer options, enable the toggle **Disable child process restrictions**.
- You can also find manufacturer-specific instructions on [DontKillMyApp.com](https://dontkillmyapp.com/).
</details>

<details>
<summary>3.7 What happens if Shizuku stops while ApkUp is downloading an update?</summary>

ApkUp will not crash and your downloaded update will not be lost. If ApkUp detects that the Shizuku service is unresponsive at the moment of installation, the app **automatically and seamlessly** falls back to Root (if enabled) or the standard Android package installer and shows the regular Android confirmation prompt.
</details>

<details>
<summary>3.8 Does "Update All" also work without Shizuku?</summary>

**Yes, of course.** Even without Shizuku, tapping **Update All** downloads all updates in the background. The only difference is that without Shizuku or Root, you briefly tap **Update** in the Android system dialog for each downloaded app.
</details>

<details>
<summary>3.9 Why does my phone recognize apps installed via Shizuku as "Installed from Google Play Store"?</summary>

This is an intentional feature of ApkUp. When ApkUp installs an app via Shizuku, it passes the parameter `-i com.android.vending` (the official package identifier of the Google Play Store) to Android. Some apps otherwise refuse to run or display warnings if they detect they were updated outside the Play Store. Thanks to this attribution, all updated apps behave as if they came directly from the official store.
</details>

## 4. Official Links & Further Resources

- [Official Shizuku Website & Documentation](https://shizuku.rikka.app/)
- [Official Shizuku Setup Guide (with screenshots)](https://shizuku.rikka.app/guide/setup/)
- [Shizuku on Google Play Store](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api)
- [Shizuku on GitHub (Open Source Code & APK Releases)](https://github.com/RikkaApps/Shizuku)
- [Preventing Background App Termination by Manufacturer](https://dontkillmyapp.com/)
- [Android Developer Documentation (Wireless Debugging)](https://developer.android.com/tools/adb#wireless-android11-command-line)
- **Next:** [Setting up Shizuku (Quick Guide)](setting-up-shizuku.md) · [Apps, Filters, Rollbacks & Backup](../manage/app-management-and-backup.md) · [Technical Architecture: Installation & WorkManager](https://app.gitbook.com/s/XSPACE_ARCHITECTURE_EN/installation-shizuku-workmanager)
