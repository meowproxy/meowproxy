# Code Signing Policy

Free code signing provided by SignPath.io, certificate by SignPath Foundation

## Project

MeowProxy is an open-source proxy client for Windows and Android. It is only a
client tool: it does not provide any built-in proxy nodes or servers. Users
import their own subscription or node links.

- Repository: https://github.com/meowproxy/meowproxy
- License: MIT
- Downloads: https://github.com/meowproxy/meowproxy/releases

## Roles

- **Authors**: Even (GitHub: [cheneva283-ops](https://github.com/cheneva283-ops)),
  the project maintainer, writes and maintains the source code and build scripts.
- **Reviewers**: Even (cheneva283-ops) reviews all changes. Contributions from
  non-committers are accepted only via pull requests reviewed and merged by the
  maintainer; no external contributor has direct write or release access.
- **Approvers**: Even (cheneva283-ops) is the sole approver for signing
  requests. Every release signing request is manually approved by the approver
  before a signature is applied.

All team members use multi-factor authentication (MFA) on GitHub and SignPath.

## Build and signing process

- Release binaries are built exclusively by GitHub Actions workflows in this
  repository, running on GitHub-hosted runners, from the public source code.
- Only binaries built from this project's own source code are submitted for
  signing. The upstream open-source sing-box core binary is downloaded from its official release at build time and included unsigned inside the package; it is not re-signed with this project's certificate.
- Each signing request is submitted from the release workflow and requires
  manual approval by the approver named above; signing is never fully
  automatic.
- Signed artifacts are published on the project's GitHub Releases page.

## Privacy

Code signing does not collect any user data. The signing service only
receives the built Windows binaries for signing; no user information,
telemetry, or usage data is sent to SignPath or any third party as part of
the signing process. MeowProxy itself contains no telemetry or tracking.

## Attribution

Free code signing provided by SignPath.io, certificate by SignPath Foundation
