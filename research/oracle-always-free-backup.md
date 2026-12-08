# Is an Oracle Always Free server enough? tampung's note

Status: the documented Oracle allowances, idle-reclamation rules, conflicting inactivity texts, trial-versus-free-tier distinction and Object Storage retention details moved to Kaji on 8 Dec 2026: [Free hosting and storage: what the vendor pages say](https://vanipy.com/kaji/free-hosting/) ([source note](https://github.com/irvan-putra/kaji/blob/main/docs/free-hosting.md)). Read 18 Nov 2026 from Oracle's own pages; no Oracle account, VM, bucket, API key, payment verification, retention lock or subscription was created or changed. This file keeps tampung's verdict.

## tampung's verdict, unchanged

**Yes for a small restic/rest-server experiment in compute/storage terms. Not recommended as the only dependable recovery copy.** The main concern is Oracle's right to reclaim idle free compute and suspend/terminate inactive accounts, not CPU power. A low-traffic phone backup receiver may meet the idle criteria precisely because it is efficient.

A modest Linux VM with a separately controlled rest-server `--append-only` endpoint can protect old repository contents from deletion through the phone's writer credentials. It does not protect them from the VM's root user, OCI administrator, account takeover/closure, provider reclamation or a storage mistake. An independent second copy remains necessary for important data.

Oracle is good enough to **try** a server-enforced append-only backend without buying hardware, if signup and Always Free capacity work: an experiment/secondary recovery store, not an unattended sole backup guarantee. Do not remove Drive or turn on OCI resources based solely on this research. The next useful question, only if setup is desired, is whether there is an existing Oracle account and what its actual free-region/capacity limits are, not a request for passwords or a paid upgrade.
