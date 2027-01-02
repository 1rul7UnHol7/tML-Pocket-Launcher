---
name: build-release-supply-chain
description: Review build, release, dependency, signing, artifact, and GitHub Actions integrity for tML Pocket Launcher. Use for workflow changes, release automation, submodules, runtime downloads, signing configuration, checksums, or third-party binaries.
---

# Build and release supply chain

Make release output reproducible enough to inspect and safe to publish without leaking credentials or unverified game content.

## Scope

- `.github/workflows/`
- `scripts/build/`
- `scripts/checks/`
- `.gitmodules`
- `THIRD_PARTY_NOTICES.md`
- Android runtime and native asset manifests

## Workflow

1. Inspect workflow triggers, permissions, checkout depth, submodule revisions, tool versions, caches, external download URLs, and artifact paths.
2. Verify downloaded references and runtime files have explicit versions and validation before entering a build.
3. Check signing material is created only from secrets, has restrictive permissions, is not printed, and is removed on success or failure.
4. Confirm APK signatures, ABI variants, SHA-256 checksums, release target commit, draft or publish behavior, and artifact retention.
5. Keep generated APKs, game packages, personal saves, logs, and local machine paths out of Git.
6. Review third-party notices and license files when adding or replacing binaries or source.

## Required checks

Run the local verification that matches the change, inspect the YAML diff, and use `git diff --check`. For release changes, verify the signed artifact with `apksigner` and compare generated checksums. A local debug APK is not evidence that the signed release workflow is correct.

## Completion report

Report workflow permissions, pinned inputs, secret handling, artifact verification, checksums, license updates, and any CI-only validation that remains.
