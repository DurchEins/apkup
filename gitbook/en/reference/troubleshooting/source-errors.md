---
description: Direct self-help for DNS timeouts, HTTP 401/403/429 rate limits, APKMirror 404 & Cloudflare challenges, signature conflicts, and custom repos.
icon: triangle-exclamation
layout:
  width: wide
---

# Troubleshooting Source Errors

When checking for updates or downloading packages, ApkUp communicates with multiple independent providers (**Google Play Store**, **APKMirror**, **F-Droid / IzzyOnDroid**, **GitHub**, **GitLab**, and **Codeberg / Forgejo**). Use the overview below to jump directly to the error category you encountered.

## Error Reference Overview

| Error / Symptom | Likely Cause | Jump to Solution |
| :--- | :--- | :--- |
| `UnknownHostException` / `Unable to resolve host` | Private DNS (DoH/DoT), ad-blocking VPN, or offline state | [DNS & Connectivity](#network-connectivity) |
| `SocketTimeoutException` / `Read timed out` | Upstream latency, mobile handover, or source cooldown | [Connection Timeout](#connection-timeout) |
| `HTTP 403 API rate limit exceeded` (GitHub) | Unauthenticated 60 req/hr IP cap exhausted | [GitHub Rate Limit](#github-rate-limit) |
| `HTTP 429 Too Many Requests` (Google Play) | Anonymous guest session temporarily throttled | [Play Store Rate Limit](#play-store-rate-limit) |
| `HTTP 401` / `403` (GitLab / Codeberg) | Private repo or expired / missing PAT read scope | [GitLab / Codeberg Auth](#gitlab-auth-error) |
| `HTTP 404` on APKMirror | CDN variant propagation delay | [APKMirror 404](#apkmirror-404) |
| Cloudflare challenge or external browser prompt | Anti-bot protection on shared/VPN IP | [Cloudflare & Browser Fallback](#apkmirror-cloudflare) |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | Signing key mismatch between installed APK and source | [Signature Conflicts](#signature-conflicts) |
| *"No matching release asset found"* | Only source archives or wrong `owner/repo` / asset regex | [Custom Repo Linking](#custom-repo-linking) |

## 1. Understanding the Error Types

1. **Network & Source Check Failures:** The remote server was unreachable, rate-limited the request, or returned an HTTP error.
2. **Package & Installation Failures:** The download completed, but Android's `PackageManager`, ApkUp's pre-install compatibility check (`minSdk` / `ABI`), or cryptographic signature verification rejected the package.

<a id="network-connectivity"></a>
<a id="dns-resolution-failed"></a>
## 2. Network & Connectivity (`DNS` & `Timeout`)

<a id="connection-timeout"></a>
<details>
<summary>DNS Resolution Failed (UnknownHostException)</summary>

- **Symptom:** `UnknownHostException`, `dns lookup failed`, or `Unable to resolve host`.
- **Cause:** Your device could not resolve the server hostname (e.g., `api.github.com`, `gitlab.com`, `codeberg.org`, or `apt.izzysoft.de`). Common culprits are Private DNS (DoH/DoT), VPN ad-blockers (AdGuard, NextDNS, Pi-hole), or switching networks.
- **Solution:**
  1. Confirm general internet connectivity in your browser.
  2. Temporarily set **Android Settings → Network & Internet → Private DNS** to *Automatic*.
  3. Allowlist repository domains in any ad-blocking VPN (`github.com`, `gitlab.com`, `codeberg.org`, `apkmirror.com`, `apt.izzysoft.de`, `f-droid.org`).
</details>

<details>
<summary>Connection Timeout (SocketTimeoutException)</summary>

- **Symptom:** `SocketTimeoutException` or `Read timed out`.
- **Cause:** The remote server took too long to respond (peak traffic or high-latency mobile connection).
- **Solution:**
  1. Pull down on the **Updates** tab to retry.
  2. If one specific source times out repeatedly, open **Setup → Update Sources → Source Priority & Status** to inspect cooldowns, or temporarily toggle that source off in **Setup**.
</details>

<a id="auth-and-rate-limits"></a>
## 3. Authentication & Rate Limits (`HTTP 401`, `403`, `429`)

<a id="github-rate-limit"></a>
### GitHub Rate Limit Exceeded (`HTTP 403`)

- **Symptom:** `HTTP 403: API rate limit exceeded`.
- **Cause:** GitHub limits unauthenticated requests to **60 requests per hour per IP**. Tracking many GitHub apps or sharing a VPN/public Wi-Fi IP exhausts this quickly.
- **Solution:** Add a free **GitHub Personal Access Token** (raises the limit to **5,000 requests/hour** and enables batched GraphQL queries). Follow the [GitHub, GitLab & Codeberg Tokens](https://app.gitbook.com/s/DcpQHyQ43kjbwjZuv1jY/sources/tokens) guide, then paste it under **Setup → GitHub → Test Token**.

<a id="play-store-rate-limit"></a>
### Google Play Store Rate Limit (`HTTP 429`)

- **Symptom:** `HTTP 429: Too Many Requests` or Play Store download failure.
- **Cause:** Anonymous Play Store guest sessions (`gplayapi 4.0.0`) are temporarily rate-limited by Google, or the app is a paid/region-locked app requiring a personal license.
- **Solution:**
  1. Wait 5–10 minutes — ApkUp automatically rotates anonymous sessions with synchronized cooldown protection.
  2. Open the update card and switch to **APKMirror**, **F-Droid**, or **GitHub/GitLab** under **Alternative Sources** if available.

<a id="gitlab-auth-error"></a>
### GitLab / Codeberg Authentication Error (`HTTP 401` / `403`)

- **Symptom:** `HTTP 401 Unauthorized` or `HTTP 403 Forbidden`.
- **Cause:** The linked project is private, belongs to an internal group, or your stored Personal Access Token expired/lacks scope (`read_api` for GitLab, `read:repository` for Codeberg/Forgejo).
- **Solution:** Open **Setup → GitLab** (or **Codeberg**), update your token, and tap **Test Token**.

<a id="server-errors"></a>
## 4. Server & Availability Errors (`HTTP 404`, `5xx`)

<a id="apkmirror-404"></a>
### APKMirror `404 Not Found`

- **Symptom:** ApkUp detects a new APKMirror version, but downloading fails with `HTTP 404`.
- **Cause:** APKMirror's RSS/API feed occasionally publishes a release before all architecture variants finish propagating across CDN nodes.
- **Solution:**
  - Wait 15–30 minutes and retry.
  - Tap the app card and choose **Open in Browser** to inspect the variant page directly.

### Upstream Server Errors (`HTTP 500`, `502`, `503`, `504`)

- **Symptom:** `502 Bad Gateway`, `503 Service Unavailable`, or `504 Gateway Timeout`.
- **Cause:** Temporary outage or maintenance at the upstream provider.
- **Solution:** No action needed — ApkUp's *Source Health* tracker handles temporary outages automatically and retries on your next check.

<a id="apkmirror-cloudflare"></a>
## 5. APKMirror Cloudflare Challenges & Browser Fallback

- **Symptom:** APKMirror prompts for verification or opens your browser.
- **Cause:** Cloudflare bot protection flagged automated traffic or your VPN/proxy IP.
- **Solution:**
  1. When Cloudflare triggers a challenge during a foreground download, ApkUp opens an **in-app WebView** so you can complete the check without leaving the app.
  2. If it runs in the background or still fails, ApkUp automatically opens your device browser as a seamless fallback and enforces a 10-minute per-app cooldown to prevent repeated blocks.

<a id="signature-conflicts"></a>
## 6. Installation & Signature Conflicts (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`)

- **Symptom:** Android rejects installation with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, or ApkUp flags a **Signature Mismatch** warning.
- **Cause:** Every Android app update must be signed with the **exact same private cryptographic key** as the installed app. Cross-updating between different signers (e.g., Google Play vs. F-Droid build servers vs. developer GitHub release) is blocked by Android and ApkUp's pre-install verifier.
- **How to Resolve:**
  1. Open the update card and pick a matching source under **Alternative Sources** (or pin the app to its original source).
  2. If you intentionally want to switch signers (e.g., Play Store → GitHub), **uninstall the existing app first** (back up its data beforehand!) and install the new build cleanly.
  3. **Exporting APKs (`Save APK`):** Saving an `.apk` locally still works even if the installed app uses a different signature — ApkUp verifies file/archive/SHA-256 integrity without blocking local export.

{% include "../.gitbook/includes/signature-protection.md" %}

<a id="custom-repo-linking"></a>
## 7. Custom Repository Linking & Asset Matching

- **Symptom:** *"No matching release asset found"* or repository lookup error.
- **Cause:** The release only contains source archives (`.zip` / `.tar.gz`), desktop binaries, an incompatible CPU architecture (`ABI`) / `minSdk`, or a custom asset filename that doesn't match your filter.
- **Solution:**
  1. Verify on the repository's Releases page that a compiled Android `.apk` exists.
  2. Check your repository slug format in **Apps → Link Repository**:
     - GitHub: `owner/repository`
     - GitLab: `group/project` or nested `group/subgroup/project`
     - Codeberg / Forgejo: `owner/repository` (plus custom host if self-hosted)
  3. If the release ships multiple APK variants (e.g., FOSS vs. Play or architecture splits), add an optional **APK Asset Regex** and test it live in the repository sheet.

<a id="fdroid-and-codeberg"></a>
## 8. F-Droid / IzzyOnDroid & Codeberg / Forgejo Issues

- **F-Droid / IzzyOnDroid:** If a custom repository fails certificate verification (`TOFU` or fingerprint mismatch), open **Setup → F-Droid & IzzyOnDroid**, verify the HTTPS URL and 64-character SHA-256 fingerprint, and see the [F-Droid & Index V2 Guide](https://app.gitbook.com/s/DcpQHyQ43kjbwjZuv1jY/sources/fdroid-index-v2).
- **Codeberg / Forgejo:** Self-hosted Forgejo instances must use `https://` and expose the standard `/api/v1/repos/.../releases` endpoint. See [GitHub, GitLab & Codeberg Tokens](https://app.gitbook.com/s/DcpQHyQ43kjbwjZuv1jY/sources/tokens) for private repos.

<a id="diagnostic-checklist"></a>
## 9. Quick Diagnostic Checklist

{% stepper %}
{% step %}
### Pull to Refresh

Pull down on the **Updates** tab to re-run source checks.
{% endstep %}

{% step %}
### Inspect Source Priority & Status

Check **Setup → Update Sources → Source Priority & Status** to see if any provider is currently in a temporary cooldown.
{% endstep %}

{% step %}
### Test without VPN / Private DNS

Temporarily test without a VPN ad-blocker or Private DNS if DNS or Cloudflare challenges persist.
{% endstep %}

{% step %}
### Add a Free Forge Token

Add a free **GitHub / GitLab / Codeberg Token** for larger repository lists.
{% endstep %}

{% step %}
### Export Sanitized Diagnostics

Open **Setup → Advanced Settings → Backups, Rollbacks & Diagnostics → Diagnostics**, export or share the redacted report, and attach it to a [GitHub Issue](https://github.com/DurchEins/apkup/issues).
{% endstep %}
{% endstepper %}
