# Releasing Taiga xUI Community

The **Release** workflow runs Monday–Friday at 03:00 UTC (06:00 Moscow) on the default branch, with scheduled retries. GitHub can delay scheduled runs; automatic runs and daily clock dispatches check the Moscow weekday at execution time before planning a release. Saturday and Sunday are skipped. A manual run without the `daily` flag remains available on weekends. A manual run on `main` defaults to `plan_only=true`; it can select an explicit numeric version and channel, or use the daily next-minor plan. Automatic releases use Stable, e.g. `v0.14.2 → v0.15.0`. No new commits since the latest stable release means no release. An existing beta or an unrecognized tag may require reconciliation instead of jumping over it.

Production writes are off unless the repository variable `TAIGA_MARKETPLACE_PUBLISH_ENABLED` is exactly `true`. Keep it unset until the repository owner approves real publication. With the gate open, scheduled runs can publish; manual runs still require `plan_only=false`. Do not replace the previously configured Marketplace token or signing secrets. No PR run can publish.

## Candidate and dry-run

The planner considers first-parent commits on `main` after the last stable tag, and takes the newest one whose latest observed **Build** push run succeeded. This lets a queued or red tip wait without skipping a prior verified candidate. Manual releases use the same CI gate. Publication checks that the exact candidate still belongs to `main`.

The release dry-run runs tests, builds the versioned CLI and plugin, checks package structure, icons and compatibility, and previews the changelog range without creating a tag, signing with production credentials, changing PR labels or uploading to Marketplace. The PR workflow exercises the same build without the production gate, using its prospective merge commit. A publication additionally verifies the signature, generates release notes and uploads the exact signed ZIP. The GitHub Release includes that ZIP, the versioned CLI and GitHub-generated changelog.

## Recovery

There is one writer for scheduled and manual runs. The annotated tag binds the version to the exact candidate commit and channel; it is never moved. A draft GitHub Release records three steps:

| Checkpoint  | Meaning                                | On rerun                                                                                                        |
| ----------- | -------------------------------------- | --------------------------------------------------------------------------------------------------------------- |
| `ready`     | No Marketplace request has been issued | Verify the draft ZIPs and continue                                                                              |
| `attempted` | Request could have reached Marketplace | Stop. Check the exact plugin/version/channel in the Marketplace vendor dashboard, including pending submissions |
| `accepted`  | Marketplace acknowledged the upload    | Finish the existing GitHub draft without uploading again                                                        |

Only set `marketplace_confirmed=true` on a manual run after confirming the existing submission in the vendor dashboard. If the vendor dashboard does not establish the outcome, investigate before removing or altering a checkpoint. Never delete or move the tag to force a second submission. An already published stable version with an acceptance receipt is a no-op. An old, unmarked tag is deliberately not adopted automatically. Marketplace review/visibility is independent of an accepted upload, so check the vendor dashboard and public listing before declaring the release live.

### Reconcile a GitHub-only release

Do not create a release in the GitHub UI to trigger Marketplace upload. The Release workflow is the writer. A manually published stable GitHub Release without a Marketplace receipt blocks newer releases, even when the subsequent main Build is green. An accepted upload that has not yet been approved and listed also blocks the next stable release; the daily retry can continue after Marketplace approval.

For the exact latest public stable release with an existing tag, no release assets, and no receipt:

1. Check the Marketplace vendor dashboard for that version in the stable channel, including pending and rejected submissions. A missing public listing alone does not establish absence.
2. Dispatch **Release** from `main` with `repair_existing=true`, `version` set to the existing version, and `plan_only=true`. This verifies the exact tagged commit (which must have green main Build), without publishing.
3. Only after owner approval and confirming no existing submission, dispatch the same repair with `plan_only=false` and `marketplace_absent_confirmed=true`. The normal publication gate and signed acceptance remain mandatory. The workflow preserves the existing GitHub tag, release and notes, attaches verified assets, and records the upload checkpoint. It checks the public Marketplace listing again before upload.
4. If the run stops after `attempted`, do not request another upload. Check the vendor dashboard and reconcile using `marketplace_confirmed=true` (not `marketplace_absent_confirmed`). A missing public listing after an accepted upload may indicate review is still pending.

On December 23, v0.18.0 was manually created on GitHub without assets or an upload receipt, while Marketplace still listed v0.17.0. On December 24, the daily planner also found no new green main candidate because the Plugin Verifier executable could not be resolved. The Gradle configuration now requests the last known successful verifier version, 1.411, explicitly. The verifier and every publication check remain mandatory.

## December 2026 incident

The [Dec 20 scheduled run](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/actions/runs/50609356289) selected v0.16.0, then failed before tagging or signing: Maven Central returned HTTP 429 for Detekt's dependencies. The build step now retries only temporary Maven Central responses with bounded backoff; normal build failures and write operations are not retried. Other runs intentionally stopped for an unverified main commit; the older annotated-tag identity failure was already corrected. The old publisher also had a separate release event path and did not recover an orphan tag. The single checkpointed flow replaces both upload paths.

## Mandatory publication evidence

The publication job requires the selected commit, exact signed ZIP SHA-256, workflow run and attempt, and successful checks from the same run. A partial job rerun with older evidence requires a full rerun. The release job preserves JUnit XML before the benchmark replaces it. The required suites in release_acceptance.py reject skipped cases. Missing batch rollback or migration deadline regressions block publication until their respective fixes land. The isolated WebStorm inspection must find the synthetic migration TODO. Dialog focus is mandatory across the fixture matrix. An unresolved failure blocks publication even when the ordinary build is green. The daily minor schedule and unsigned planning runs remain separate from publishing.
