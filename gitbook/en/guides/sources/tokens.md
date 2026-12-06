---
description: Configure Personal Access Tokens for GitHub, GitLab, and Codeberg / Forgejo for higher API rate limits, GraphQL batching, and live quotas.
icon: key
---

# GitHub, GitLab & Codeberg Tokens

By default, ApkUp accesses public developer repositories on GitHub, GitLab, and Codeberg / Forgejo anonymously. However, for active users, private repositories, or hosts with strict rate limits, adding your own **Personal Access Token (PAT)** provides maximum reliability.

{% hint style="info" %}
Running into `HTTP 401`, `403`, or `429` errors? Check [Authentication & Rate Limits](https://app.gitbook.com/s/YH0kNaYk96prQogh7Fvq/troubleshooting/source-errors#3-authentication--rate-limits-http-401-403-429).
{% endhint %}

## 1. Why Do I Need an Access Token?

### GitHub Rate Limits: 60 vs. 5,000 Requests/Hour & Live Quotas

GitHub strictly restricts anonymous API requests to **60 requests per hour per public IP address**.

- If you track 15–20 apps hosted on GitHub, checking for updates twice quickly exhausts this quota.
- If you use a VPN or public Wi-Fi, other users sharing that IP also consume your quota, leading to immediate `HTTP 403 API rate limit exceeded` errors.
- Adding a **free** GitHub Personal Access Token raises your limit immediately to **5,000 requests per hour** **and enables batched GitHub GraphQL queries** (checking up to 20 repositories in a single API call instead of one REST request per app).
- Starting with **v1.49.0+** (<code class="expression">space.vars.latest_version</code>), enabled **GitHub**, **GitLab**, and **Codeberg** cards under **Setup** show your **remaining API requests** with a live **reset countdown**, and unauthenticated GitHub checks automatically use `ETag` caching plus lightweight Web/Atom release fallbacks on rate limits. You can also open **Source Priority & Status** directly under **Update Sources**.

### GitLab: Private Repositories & Subgroups

While public GitLab projects can often be browsed anonymously, many developers and organizations host repositories under multi-level subgroups or private team workspaces. A GitLab token ensures ApkUp can query release tags and asset URLs reliably.

## 2. How to Generate Your Personal Access Token

{% tabs %}
{% tab title="GitHub" %}
You can generate a free token in less than 2 minutes (GitHub recommends **Fine-grained personal access tokens**, while classic tokens remain fully supported):

{% stepper %}
{% step %}
### Open Developer settings

Sign in at [github.com](https://github.com), click your profile avatar in the top right corner, open **Settings**, scroll to the bottom of the left sidebar, and select **Developer settings**.
{% endstep %}

{% step %}
### Pick token type & permissions

Select **Personal access tokens → Fine-grained tokens** (recommended) or **Tokens (classic)**:
- **Fine-grained token:** Name it (e.g., `ApkUp-Updater`) and set Repository access to **Public Repositories (read-only)** — zero write scopes required.
- **Classic token:** Enter a note (`ApkUp-Updater`), choose an expiration, and leave all permission checkboxes unchecked for public repositories (only check `repo` if you track private repositories).
{% endstep %}

{% step %}
### Generate & copy

Click **Generate token** at the bottom of the page and copy the string immediately (`github_pat_...` or `ghp_...`). GitHub will never display it again. Saved tokens also power one-tap loading of your **Starred Repositories** inside **Setup → Backup, Import & Diagnostics**.
{% endstep %}
{% endstepper %}
{% endtab %}

{% tab title="GitLab" %}
{% stepper %}
{% step %}
### Open Access Tokens

Sign in at [gitlab.com](https://gitlab.com) (or your self-hosted GitLab instance), click your avatar in the left sidebar, select **Edit profile**, and open **Access Tokens** in the left navigation.
{% endstep %}

{% step %}
### Configure scope

Click **Add new token**, enter `ApkUp-Updater` as **Token name**, pick an expiration date, and under **Select scopes** check **`read_api`** (grants read-only access to repository releases and package assets).
{% endstep %}

{% step %}
### Create & copy

Click **Create personal access token** and copy the generated token (`glpat-xxxxxxxxxxxxxxxxxxxx`).
{% endstep %}
{% endstepper %}
{% endtab %}

{% tab title="Codeberg / Forgejo" %}
Starting with **v1.43.0+**, ApkUp supports Codeberg (`codeberg.org`) and self-hosted Forgejo instances via the v1 Releases REST API:

{% stepper %}
{% step %}
### Open Applications settings

Sign in at [codeberg.org](https://codeberg.org) (or tap **Create token on Codeberg** directly from ApkUp's Codeberg bottom sheet) and navigate to **Settings → Applications** (`https://codeberg.org/user/settings/applications`).
{% endstep %}

{% step %}
### Choose minimal read scope

Under **Generate New Token**, enter a name (e.g., `ApkUp-Updater`) and select minimal read permissions (`read:repository` for private repos; public repos require no extra scopes).
{% endstep %}

{% step %}
### Generate & paste

Click **Generate Token** and copy the resulting string into ApkUp.
{% endstep %}
{% endstepper %}
{% endtab %}
{% endtabs %}

## 3. Adding and Testing Tokens in ApkUp

ApkUp includes a built-in token validator in unified Setup bottom sheets:

{% stepper %}
{% step %}
### Open the source sheet

Open **ApkUp** on your device, go to **Setup**, enable **GitHub**, **GitLab**, or **Codeberg**, and tap the row to open its bottom sheet.
{% endstep %}

{% step %}
### Paste & test connectivity

Paste your personal access token into the input field and tap **Test Token** to verify connectivity and inspect remaining API quotas directly before saving.
{% endstep %}

{% step %}
### Save

Tap **Save**. Your token is active immediately for both manual and background checks.
{% endstep %}
{% endstepper %}

## 4. Multi-Level GitLab Subgroups (`group/subgroup/project`)

Starting in **ApkUp v1.40.1+**, the GitLab repository resolver supports arbitrary nested subgroup paths.

When linking an app to a GitLab project, you can enter:

- Standard project: `developer/app-name`
- Subgroup project: `organization/category/app-name`
- Multi-level hierarchy: `enterprise/division/team/mobile/app-name`

ApkUp automatically URL-encodes nested subgroup slugs (`enterprise%2Fdivision%2Fteam%2Fmobile%2Fapp-name`) when querying GitLab REST API v4 endpoints, ensuring releases are fetched accurately without manual configuration.

## 5. Privacy & Security FAQ

{% include "../.gitbook/includes/encrypted-tokens.md" %}

<details>
<summary>Where are my tokens stored?</summary>

Your tokens are stored exclusively on your device in Android's private, sandbox-isolated application storage encrypted at rest via **Google Tink (`AES-256-GCM`)** backed by the Android Keystore (`SecurePrefsStore`), with cloud backup disabled (`allowBackup="false"`).
</details>

<details>
<summary>Does ApkUp transmit my tokens to any third-party server?</summary>

**Never.** ApkUp enforces strict host isolation: your GitHub token is sent exclusively to `api.github.com`, your GitLab token exclusively to `gitlab.com`, and your Codeberg token exclusively to `codeberg.org` / `*.codeberg.org` over HTTPS (tokens are stripped automatically on cross-host redirects and are never sent to third-party custom domains). There are no intermediate telemetry, analytics, or proxy servers.
</details>

<details>
<summary>Can a token be revoked?</summary>

Yes, at any time. Simply visit your GitHub, GitLab, or Codeberg token management settings and click **Revoke** or **Delete**.
</details>

## Related Guides

- [Update Sources & Signature Protection](update-sources.md)
- [Troubleshooting Rate Limits & Auth](https://app.gitbook.com/s/YH0kNaYk96prQogh7Fvq/troubleshooting/source-errors#3-authentication--rate-limits-http-401-403-429)
- [Starred Repositories Import](https://app.gitbook.com/s/yBW270nSEDBpIeQBPAuO/manage/app-management-and-backup)
