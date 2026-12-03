# Security policy

## Reporting a vulnerability

Please report vulnerabilities privately using GitHub's private vulnerability
reporting: open the repository's **Security** tab and choose **Report a
vulnerability**. Do not open a public issue for a security problem.

Include the affected component and version, steps to reproduce, and the impact.
**Do not include note text, tokens, passwords or real sidecar addresses** in a
report. Use placeholders; redact logs and screenshots first.

We aim to acknowledge reports within 7 days and will coordinate a fix and
disclosure with you. This is a volunteer project, so timelines are best effort.

## Supported versions

Only the latest released version of each component receives security fixes:

| Component | Supported |
| --- | --- |
| Qt desktop client | latest release |
| Android app | latest release |
| AFFiNE sidecar | latest release |

## Scope notes

- Sidecar credentials stay on the server. Clients hold only the sidecar URL,
  token and connector name. Treat `config.yaml` like a password file.
- Use `https://` or a private network (such as a tailnet) for the sidecar. A
  plain `http://` address sends the token unencrypted.
