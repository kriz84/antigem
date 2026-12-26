# Telemetry rollout plan

[Privacy and purpose](README.md) · [Service repository](https://github.com/antigem/analytics) · [Multiplatform roadmap](../multiplatform_guide/README.md)

**Current boundary** — Service source and documentation only. No AntiGem client, production database, live collection or sponsor figures are implied by this plan.

| Phase | State |
| --- | --- |
| 1. Service source | [Source, tests and workflows](https://github.com/antigem/analytics) prepared. No execution evidence yet. |
| 2. Staging | Pending credentials and a synthetic trial. |
| 3. Reporting | Code prepared. Performance, release archive and public launch pending. |
| 4. Client | Deferred to the maintainer. |
| 5. Release | Pending client and privacy review. |

## Phase 1 • Public service source

- Publish the Worker, D1 migration, counting rules, example tests, static dashboard and GitHub workflows in a separate repository. Keep provider credentials out of both repositories.
- Default to a closed collector. Restrict the check-in body to a per-app token, version and platform. Assign the day and country at the edge. Keep the client independent of Cloudflare credentials.
- Keep decline counting separately disabled by default. An empty `POST /v1/declined` increments one UTC month counter. There is no identity, daily history, country, version or platform breakdown for a decline. This is already a summary, so the device cleanup schedule does not touch it.
- Document the privacy tradeoff of matching reinstalls. Never claim that a hash makes usage anonymous.

## Phase 2 • Private staging

- Use a dedicated D1 database and a staging Worker. Configure separate server secrets for the device index and private aggregate queries. Use synthetic data only. Keep public archiving disabled.
- Run the service tests and try duplicate, concurrent and invalid requests. Exercise a UTC date change, a release change, days with no check-ins, a month boundary, cleanup and deletion. Compare distinct totals with a small hand-counted sample. Confirm that small groups and raw tokens never reach public output.
- Exercise the decline counter on staging only. Check both switches, invalid requests, bursts, UTC month rollover and the private total after cleanup. Confirm that 19 responses stay hidden, 20 appear at month close and the public sum excludes unpublished months. Verify no change to active devices or new devices.
- Measure D1 rows read and written, storage, CPU time, request volume, retries and cleanup latency. Model 20,000 and 50,000 participating devices on a busy day. Check free-tier headroom using [current limits](https://developers.cloudflare.com/d1/platform/pricing/). Define alerts and record any missing days. Never extrapolate active users from APK downloads.
- Compare the private [HyperLogLog estimates](https://github.com/antigem/analytics/blob/main/src/sketch.js) with exact counts while the same dates are still retained. Exercise inactive days, a missing summary, a device that returns across months and a post-deletion report. Keep the registers private.

## Phase 3 • Reporting and operations

- Review access, rate limits, server logging, trusted deployment branch, retention, deletion and recovery procedures. Keep staging and production separate. Rehearse disabling collection while leaving deletion available.
- Prepare public daily, rolling and completed calendar reports. Compare like periods. Preserve the release and method used for each report. Publish aggregate snapshots with dated corrections. A public repository demonstrates how counting works but cannot prove every check-in represents a person.
- Verify the dashboard on mobile and desktop. Serve only precomputed public data. Keep device records, administrative access and credentials private. Agree on a minimum group size before publishing.
- Label the public counts as reported declines. Only publish closed monthly totals of 20 or more in dashboard history, CSV and GitHub reports. Keep the open month and unrestricted lifetime total private. Never add declines to device totals or infer acceptance rates.
- The service operator supplies Cloudflare credentials later. Enabling a public intake endpoint requires a separate release decision.

## Phase 4 • Client design, deferred

The maintainer will handle integration later. Revisit the [platform boundaries](../multiplatform_guide/SCOPE.md) and [Settings ownership rules](../multiplatform_guide/SETTINGS.md) first. Confirm target clients, Android 7 behavior, signing and channel boundaries, and the identifier policy for desktop before choosing shared Kotlin or platform-specific source.

Consent belongs to the device displaying the app. A linked PC, remote server, chroot, Termux session, profile, workspace or agent does not get its own check-in or inherit consent. Do not reuse any authentication key. Cover clean installs, upgrades, reinstalls, private use, cancellation, retries, reset and deletion. Keep debug and test builds away from production.

For the initial prompt, explain the optional empty request before the user decides. Offer the same app access either way. If enabled and disclosed, send at most one empty request on an explicit decline, without opening the identifier store. Persist the choice locally before attempting it. Do not retry, queue, follow redirects or repeat on dismissal, relaunch or withdrawal. Accepting uses the existing opt-in check-in protocol. There is no separate acceptance ping.

## Phase 5 • Release decision, deferred

- Review privacy obligations and Cloudflare processing, including the separate decision to count and publish declines. Leave `DECLINE_COUNTS_ENABLED` off until that review and the corresponding client notice are complete. Explain exactly what is public, what survives reinstall and how to stop or erase. Update the main README privacy promise, in-app guide, translated labels and Settings search in the same release as the client.
- Validate a small opt-in preview before wider rollout. Compare reports to independent download counts only as a reasonableness check. Identify the first incomplete month, outages and changes in coverage.
- If there is a problem, stop intake, retain deletion access, suspend affected reports and publish a dated correction. Never silently replace released data or report an outage as zero activity.

## Later decisions

For recent custom periods the service can count distinct participating devices. Once detail expires the operator can request an estimated total over up to 366 closed days with continuous daily summaries. The estimate does not support arbitrary historical country and version slices. Do not add monthly totals together or describe an estimate as an exact count.
