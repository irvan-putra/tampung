# Gratis append-only backup options: tampung's note

Status: the vendor and project facts (restic rest-server, Backblaze B2 pricing/keys/Object Lock, Borg, Cloudflare R2, Oracle Object Storage retention) moved to Kaji on 8 Dec 2026: [Free hosting and storage: what the vendor pages say](https://vanipy.com/kaji/free-hosting/) ([source note](https://github.com/irvan-putra/kaji/blob/main/docs/free-hosting.md)). Read 18 Nov 2026; no backend replacement, service account, bucket, retention lock, billing subscription or deployment was created, and the existing Drive prototype remains unchanged. This file keeps tampung's own conclusions.

## tampung's answer, unchanged

Two useful routes:

1. **Free software on storage you already own: restic + rest-server in append-only mode.** The clearest option when the goal is a compromised phone being unable to erase previous backups, and a PC/NAS/server is already available.
2. **Small free hosted allowance: Backblaze B2 + a tightly scoped writer key, with Object Lock if a defined retention window is wanted.** A candidate for a small experiment, not unlimited free history. Its quota behavior and no-payment state must be checked on the actual account before enabling a client.

For an absolute zero-new-service-bill requirement, the first option is stronger **if existing separately controlled storage is available**. Neither option is implemented or runtime-tested in tampung.

## Threat boundary, unchanged

Append-only protects against the backup-writing credential, not against the storage administrator, provider, account closure, a failed disk or a physical attacker. A phone holding both upload and server-admin credentials has defeated the separation. A malicious writer can fill the space or falsify timestamps, so quotas, retained-byte counts, last verified restore and anomaly alerts are part of the design; at the limit, stop new writes visibly instead of deleting the oldest good copy.

## Tampung implications, unchanged

Keep the Drive experiment and its honest warning; do not silently replace it. Add a future capability label per backend: application-only append-new, writer-enforced no-delete, timed provider retention, or independent offline copy. A checkbox labelled append-only must not make these sound equivalent.

Whichever backend is later chosen, show: who can delete (phone writer, server admin, storage account owner, provider); snapshot/version count, retained bytes, oldest protected snapshot and last restore test; retention expiration and what happens at quota; current free allowance, remaining headroom and an estimate clearly separated from a bill. No auto-upgrade, paid account activation, silent prune or retention reduction.

An account, key or server decision is **not needed to read this research**. Actual setup would require its own authorization and a bounded synthetic test.
