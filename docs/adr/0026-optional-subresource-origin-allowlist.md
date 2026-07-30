# ADR-0026: Optional Subresource Origin Allowlist

Status: Proposed

Date: 2026-07-30

## Context

ADR-0007's non-goals explicitly deferred subresource origin filtering: "Filtering subresource connections (XHR/fetch/img/script/css) via `shouldInterceptRequest`. Subresource origin control continues to rely on the website's own CSP and the WebView's mixed-content/scheme settings."

Current behavior: `HardenedWebViewClient.shouldInterceptRequest` (lines 180–198) blocks six dangerous schemes (`file`, `content`, `data`, `javascript`, `intent`, `http`) but passes all HTTPS subresources through to `super.shouldInterceptRequest()` with no origin check. This means any embedded resource pointing to an arbitrary HTTPS origin — `<img src="https://evil.example/steal">`, a stealth XHR, a third-party `<script>` tag — succeeds without consent.

The site's own CSP is unreliable: WebView does not enforce CSP for subresources the same way a browser does, and the site owner may not control all loaded content (e.g., inline scripts, user-generated HTML, or supply-chain compromises).

A per-app, config-driven subresource allowlist closes this gap. It is opt-in to avoid breaking existing apps.

## Decision Drivers

- **Security containment** — Every outbound connection from the WebView must be either explicitly allowed by config or blocked. ADR-0001's invariant that "the WebView is not a browser" requires subresource connections to be covered.
- **Opt-in granularity** — Not all apps need subresource filtering. Some sites are fully controlled and their CSP is sufficient. The feature must not force apps that don't need it to enumerate every third-party origin.
- **Config-driven, not code-driven** — The allowlist must be editable without recompiling the runtime template, consistent with how `allowedOrigins` works for navigation.
- **Three-state semantics** — "Feature not configured" (pass-through), "feature enabled with block-all" (empty list), and "feature enabled with allowlist" (non-empty) are meaningfully different and must not be conflated.
- **Operational signal** — Blocked subresources must surface user feedback by default, but known/intentionally-blocked origins (e.g., ad networks) need a silence mechanism.

## Considered Options

- **Option 1: Status quo** — No subresource origin checking. Rely on CSP and scheme-level blocking.
- **Option 2: Mandatory subresource filter** — Always require subresource origins; block all HTTPS subresources not in the allowlist. Backwards-incompatible.
- **Option 3: Union model** — A single `subresourceOrigins` list that supplements `allowedOrigins`. Subresources allowed if in either list.
- **Option 4: Independent allowlist with three-state semantics** — `site.subresourceOrigins` is optional and separate. `null` (absent) = pass-through. Empty list = block all. Non-empty = allow only listed origins.

## Decision

We will choose **Option 4: Independent allowlist with three-state semantics**.

The `SiteConfig` model gains two nullable fields:

- `subresourceOrigins: List<String>?` — Controls HTTPS subresource filtering via `shouldInterceptRequest`. When absent, the filter is inactive. When present and empty, all HTTPS subresources are blocked. When present and non-empty, only listed origins are allowed.
- `subresourceBlockSilence: List<String>?` — Origins whose blocked subresources produce no snackbar. The request is still blocked (403 response) and logged.

Blocked subresources that are not silenced emit a snackbar message via the existing `showBlockedMessage()` path, matching the behavior of blocked navigations.

The three-state semantics for `subresourceOrigins`:

| YAML state | Parsed value | Runtime behavior in `shouldInterceptRequest` |
|---|---|---|
| Key absent | `null` | Pass through all HTTPS subresources. Only dangerous schemes blocked. |
| `subresourceOrigins: []` | `emptyList()` | Block **all** HTTPS subresources. None allowed. |
| `subresourceOrigins: ["https://cdn.example.com"]` | non-empty list | Allow only listed origins. Block everything else. |

## Rationale

Option 1 is insufficient — it leaves a documented gap that contradicts ADR-0001's containment invariant. Option 2 is backwards-incompatible and forces all existing apps to enumerate third-party CDNs, fonts, and analytics, even for sites that are fully trusted. Option 3 couples navigation and subresource origins, blurring their security boundary — a CDN that serves assets should not automatically become a navigation target. Option 4 provides the tightest default (block-all on empty list) for apps that want it, the loosest default (pass-through when absent) for apps that don't, and keeps the two allowlists semantically separate.

The silence list is separate rather than implicit because it is an operational concern, not a security one. Origins in `subresourceBlockSilence` are still blocked — the silence flag only suppresses user-facing noise.

## Consequences

### Positive

- Apps that opt in gain per-request origin enforcement for all HTTPS subresources, closing the gap identified in ADR-0007.
- Empty-list mode provides block-all as the tightest security posture without requiring special config.
- `subresourceBlockSilence` prevents snackbar spam for known third-party origins (ad networks, analytics, etc.) while maintaining the block.

### Negative

- Apps with `subresourceOrigins` configured must enumerate all third-party resource origins (CDNs, font services, OAuth widget endpoints). Failure to enumerate breaks page rendering without console-level diagnostics visible to end users.
- The three-state semantics (`null` vs `emptyList` vs non-empty list) depend on `ConfigLoader.kt` distinguishing absent from empty. The existing `getFromAppConfigList()` conflates them (both return `null`). A new `getFromAppConfigNullableList()` is required.

### Operational

- `AppGenerator.kt` must emit `SUBRESOURCE_ORIGINS` and `SUBRESOURCE_BLOCK_SILENCE` into the generated `AppConfig.kt` with correct null semantics. This is a template change only — no dual-template sync is needed because `settings.gradle.kts` bootstrap does not reference config values.
- `ConfigValidator.kt` gains validation for the new fields (HTTPS-only, wildcard rules) but no cross-field validation against `allowedOrigins`.
- The `verifyConnectionContainment` task requires no changes. The feature lives entirely within `shouldInterceptRequest` and does not introduce forbidden symbols.

## Alternatives Considered

### Option 1: Status quo — No subresource origin checking

Keeps current behavior. No config changes, no runtime changes. Gap remains: cross-origin subresources are not origin-checked. Rejected because ADR-0001's containment invariant requires all outbound connections to be either allowed or blocked.

### Option 2: Mandatory subresource filter

Always requires subresource origins in config. Blocks all HTTPS subresources not in the allowlist. Rejected because it is backwards-incompatible — all existing apps would break immediately, requiring enumeration of every third-party resource origin. The cost is disproportionate for apps whose sites are fully controlled.

### Option 3: Union model (`subresourceOrigins` supplements `allowedOrigins`)

Permits subresources if the origin is in either `allowedOrigins` or `subresourceOrigins`. Rejected because it couples navigation and subresource security boundaries. A CDN origin that serves fonts should not automatically become a navigation target. The independent model keeps the two boundaries explicit.

## References

- ADR-0001: `docs/adr/0001-secure-android-webview-template-apps.md` — Original containment invariant
- ADR-0007: `docs/adr/0007-enforce-origin-allowlist-on-non-main-frame-navigations.md` — Non-goals section explicitly defers subresource filtering
- ADR-0010: `docs/adr/0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md` — `AGP9-RESOURCE-BLOCK` item: current scheme-level blocking in `shouldInterceptRequest`
- `HardenedWebViewClient.kt:180-198` — Current `shouldInterceptRequest` implementation
- `OriginAllowlist.kt:51-73` — Current `isAllowedOrigin` / `isAllowedForNavigation`
- `OriginAllowlist.kt:159-184` — Wildcard matching in `isHostAllowed` / `matchesHostname`
