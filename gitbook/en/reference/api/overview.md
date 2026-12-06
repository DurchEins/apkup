---
description: Reference overview of the third-party HTTP endpoints ApkUp consumes on-device, host-isolated token auth, and rate-limit fallbacks.
icon: code
---

# Source Endpoints (OpenAPI)

ApkUp runs **100% locally on your Android device** with zero backend proxy or telemetry servers. The OpenAPI specification registered in this space (`apkup-source-endpoints`) documents the **external upstream HTTP endpoints** ApkUp reads when checking for app updates, testing Personal Access Tokens, or verifying F-Droid Index V2 catalogs.

{% hint style="info" %}
These endpoints belong to the respective upstream providers (**GitHub**, **GitLab**, **Codeberg / Forgejo**, and **F-Droid / IzzyOnDroid**) — except for ApkUp's own static `sponsors.json` metadata.
{% endhint %}

## Authentication & Token Isolation

{% include "../.gitbook/includes/encrypted-tokens.md" %}

- **GitHub (`api.github.com`):** Accepts `Authorization: Bearer <PAT>` (increases quota from 60 to 5,000 req/hr and enables `/graphql` 20-repo batching) plus `If-None-Match` ETag caching.
- **GitLab (`gitlab.com` or custom HTTPS host):** Accepts `Authorization: Bearer <PAT>` (`read_api` scope) and supports URL-encoded nested subgroup paths.
- **Codeberg / Forgejo (`codeberg.org` or custom HTTPS host):** Accepts `Authorization: token <PAT>` on `/api/v1/...`.
- **Cross-host redirect protection:** Authorization headers are never forwarded across cross-host HTTP redirects.

## Live Quota Telemetry & Fallbacks

- Every GitHub, GitLab, and Codeberg response refreshes `X-RateLimit-Remaining` / `RateLimit-Remaining` and reset timestamps inside `SourceHealthTracker`, displayed live in **Setup**.
- If unauthenticated GitHub REST requests hit `HTTP 403` / `429`, `GitHubRepository` falls back to lightweight Atom release feeds (`/{owner}/{repo}/releases.atom`) and per-app cooldown guards.

## Related Documentation

- [Update Sources & Signature Protection](https://app.gitbook.com/s/DcpQHyQ43kjbwjZuv1jY/sources/update-sources)
- [Architecture: Sources, Networking & Parsing](https://app.gitbook.com/s/3Y3NWz5WRLaSHvZhgrK1/update-sources-networking)
- [Troubleshooting Source Errors](../troubleshooting/source-errors.md)
