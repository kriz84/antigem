# Optional usage statistics for AntiGem

**Proposal and service source only.** AntiGem has no client for this service. Nothing here turns on data collection. TelemetryDeck was removed in 2.0.8-beta.2. The [current privacy statement](../../README.md#privacy) still applies.

[Rollout plan](PLAN.md) · [Service source and setup](https://github.com/antigem/analytics) · [What the server accepts](https://github.com/antigem/analytics/blob/main/docs/protocol.md)

## Why count activity?

A GitHub download might be a new installation, a retry or an update. Someone can keep using a release for months without downloading another file. We want to know how many participating devices still open AntiGem, which versions need support and how usage changes between releases.

Prospective sponsors also ask about audience size and countries. We'd like to give everyone the same dated, public statistics and explain how we counted them. Sponsors would get aggregate figures only. Participation would be voluntary and would have no effect on features.

## A check-in on an active day

The proposed client would explain the choices before sending anything. If you agree to share activity, using the app in the foreground would trigger at most one accepted check-in per UTC day. A retry would count only once. The app would never wake up to report activity. Background services, updates and connected hosts would not count as separate users.

| Data | Purpose |
| --- | --- |
| Stable app-specific pseudonym | Count a returning device once within a date range, even across updates and usually across reinstalls on Android. |
| App version, including a preview suffix | Measure release adoption. |
| Platform family | Distinguish Android and possible future desktop clients. |
| UTC date assigned by the service | Count active days without measuring session length. |
| Approximate country from Cloudflare | Estimate audience by country. A VPN or network gateway can change this estimate. Unknown countries stay unknown. |

Only the first three fields belong in the request body. The service rejects extra fields. It accepts no account identifiers, names, email addresses, chat content, prompts, code, project names, files, URLs, terminal commands, agent choices, API keys, advertising IDs, IMEIs, serial numbers or precise coordinates. There are no screen recordings, click events or duration measurements.

## If you decline

You can use AntiGem without sharing activity. The service has an optional, separately disabled counter for **reported declines**. If a future release uses this counter, it must tell you before you choose. Explicitly declining on the initial prompt would send one empty request. The app would keep your choice locally and send no activity check-ins. Dismissing the prompt, opening the app again or turning off previously enabled telemetry would send no decline request.

The decline request has no body, device ID, account, app version, platform or country field. Cloudflare still handles the network connection, including the IP address. The Worker skips the IP and country lookups for this route and increments one number for the UTC month. There is no individual entry to look up or delete. If the feature is off, declining sends nothing.

## What a stable ID means for participants

We want to recognize a returning app installation on the same device profile. That makes check-ins **linkable**. Hashing alone cannot make that history anonymous. The Android proposal derives a token locally from a dedicated AntiGem analytics namespace and the scoped Android ID. The raw identifier must stay on the device. No local bridge, MCP, account or Device Link credential may be used. The service applies a second, secret-keyed transformation before indexing the token.

Android 8 and newer [scope Android ID](https://developer.android.com/reference/android/provider/Settings.Secure#ANDROID_ID) to a device, Android user and signing key. A profile change, factory reset or a different signing key can yield a new value. A reinstall must ask for permission again, even if the token would be the same. Older Android versions and desktop need a separate decision before any client ships. The proposal does not require Google Play services.

## Why our own Cloudflare service?

Keeping the [Worker, database schema and report logic](https://github.com/antigem/analytics) in a small public repository lets people inspect the exact fields and counting rules. We can reject extra data at the boundary, avoid general analytics SDKs, and choose when to discard details. One network request provides the country estimate without another location service or GPS permission.

Cloudflare processes the network connection, including the source IP. The Worker uses a short-lived derived rate-limit key for check-ins and deletion. Declines share a single rate limit at each Cloudflare location. The service omits IP addresses and request headers from D1 and disables Worker invocation logs. Infrastructure processing and backups still exist. We cannot promise that the network provider never sees an IP address.

## What we keep

- **Recent activity** includes the current UTC calendar month and the preceding three by default. Each device record keeps a compact set of active days and the country, version and platform on the first check-in or a change. There is no list of sessions. Older months drop out of queries at the boundary and are removed in scheduled batches or when the device next reports.
- **Long-term device state** includes the keyed pseudonym, first and latest reported dates, and latest country, version and platform. These remain until deletion. Without this record, someone returning after a long break could look new.
- **Private daily summaries** let the operator estimate how many different devices reported across older periods without keeping a list of all those devices for each day. The estimate is labeled separately. It cannot recover individual history or an old custom breakdown.
- **Reported declines** are kept as monthly totals indefinitely. Each month with responses takes one database row. There are no daily decline counts or per-device records to remove after three months. The operator can see the running month and the sum of all months.
- **Public reports** contain totals, broad breakdowns and the reporting period. Reports can remain available indefinitely. Small groups are withheld or combined. There is no public device search, individual timeline or arbitrary combination of filters.

The planned client must offer a way to stop future sends and a separate way to delete the device record. An offline deletion needs confirmation from the service. Uninstalling alone cannot request deletion. [D1 recovery copies](https://developers.cloudflare.com/d1/reference/time-travel/) can outlive a deletion. Daily statistical summaries and published reports remain. Copies downloaded by other people cannot be recalled.

## Reading the numbers

An active device is a participating device profile with a successful foreground check-in in the stated period. Ten active days for the same token count as one monthly active device. We use its last reported version and country **within that period**. New means first observed by this service. Devices first seen at launch include existing users.

These counts cannot establish unique people, currently installed copies, uninstalls or how many people saw a sponsor. Opt-outs, offline use, resets, multiple devices, abuse and outages all affect results. We will label self-reported data, identify partial periods, and keep [GitHub downloads](../../README.md#github-downloads) separate. Summing daily unique counts overstates monthly reach.

The public dashboard shows **reported telemetry declines** separately so readers know activity figures cover only participating devices. Completed months with at least 20 responses appear in the dashboard, CSV and [monthly GitHub reports](https://github.com/antigem/analytics/releases). Only those months contribute to the public total. There is no separate acceptance event.

A single person might decline on two installs or opt in later. Offline or blocked requests can go missing, and anyone can submit a fabricated request. We cannot tell whether someone who declined still uses the app. Adding these responses to active devices, or using them to calculate an opt-in rate, would mislead readers.

Public activity reports cover closed UTC days, trailing 7 and 30 days and completed calendar months. The dashboard groups or withholds cells smaller than 20. Separate country, version and platform lists prevent public filtering down to individual combinations. The operator can run exact queries over retained detail privately. Older custom periods can only give an estimated total, and only when all daily summaries exist.

Before any release with check-ins or decline counting, we will update this explanation, the main README, the in-app guide and the consent screen to match what actually ships.
