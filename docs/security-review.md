# Security review

## Scope

Reviewed the Android manifest, alarm entry points, WebView bridge and rendering, update flow, and email Worker source. This is a targeted source review with automated tests. It does not include a penetration test, deployed cloud configuration verification, or a complete audit of third-party services.

## Changes

- Restricted alarm activities and receivers to the app. The system next-alarm shortcut opens the app without triggering an alarm.
- Restricted WebView file access and mixed content, denied arbitrary web permission requests, limited geolocation to the local app origin, and added a content security policy.
- Escaped user and remote reminder data in HTML and removed inline remote reminder handlers. Removed unverified remote code updates in favor of the repository's HTTPS releases page.
- Disabled Android cloud backup of app data. Device-to-device behavior can vary by manufacturer and Android version. Users should keep this in mind when moving to a new phone.
- Made email code attempts and consumption atomic in the Worker. Limited request bodies while reading them. Added tests for concurrent verification.
- Removed automatic scheduling of incoming Family & Friends reminders. Public topics cannot authenticate trusted IDs, so recipients now approve each reminder. Incoming payloads are validated before display.
- Excluded local Worker state and development secrets from Git.

## Remaining risks

Family reminders use public ntfy.sh topics. Anyone who knows a VC ID can access its topic and impersonate a sender. Messages are visible to the transport provider. Treat IDs as sensitive and verify reminders before accepting them. A production design for sensitive reminders needs authenticated, authorized messaging and an appropriate privacy review.

The Worker changes require deployment and verification by the service owner. Origin checks alone do not authenticate clients. Configure server-side abuse controls, secrets and monitoring. The local offline npm audit results depend on available advisory data and do not cover Android dependencies.

Before publishing, sign and verify the release build, review the merged manifest and dependency advisories, test permission flows and review foreground service requirements for any app store distribution. Physical overnight testing remains necessary.
