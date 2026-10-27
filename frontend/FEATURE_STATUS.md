# Frontend feature and integration checklist

Mock mode is the default for local UI development; set `VITE_API_MODE=gateway` to use the backend API clients. Gateway API clients are implemented for the listed services, but live credentials and service availability are required, and the integrations have not been verified end to end. Demo-only areas are called out below.

| Area | Frontend coverage | Real integration limits |
| --- | --- | --- |
| Identity | Sign-in, TOTP, password onboarding/MFA setup, reset, session restoration/expiry/logout | Requires deployed Cognito and User Management; not live-verified here |
| Clients | Search/pagination, create/edit, detail, manual verification, profile/activity, guarded deletion | API client uses current manual verification contract in gateway mode; NRIC checksum rejection remains demo-only |
| Accounts | Per-client list, detail, creation, deletion confirmation and dependency errors | Deletion requires transaction-reference service; no transaction screens |
| Team | Invitation/resend, user profile edits, disable/enable/delete, password/MFA recovery, email change, promotion demo | Real promotion is disabled while client handover adapter is unavailable |
| Profile/security | Own name/email change, email code, password change and reauthentication | Requires live identity/email delivery; not live-verified here |
| Audit | List, export current page, actor lookup and read-only event detail | Detailed decrypted client change entry exists only in prototype and is not requested in gateway mode |
| Client requests | Sample inbox/filtering, case detail, review/notes/replacement/decisions, specialist handover | Preview only; no request backend or real case persistence/execution |
| Outreach | Agent queue, client history/timeline, attempts/callbacks; admin campaign CRUD/lifecycle/stats, closures; client transaction context | Gateway API integration with Engagement & Outreach; mock mode uses captured synthetic backend fixtures with scripted transitions. See engagement-outreach.md for setup and validation limits. |
| Deployment configuration | Runtime API/Cognito configuration retained, local proxies, gateway mode required for deployable builds | Hosting/API routing are owned by ongoing infrastructure work |

## Review sequence

1. Sign in as sample Agent, Admin and Root Admin and review the available navigation.
2. Review client creation/edit/verification and account list/create/detail/delete states.
3. Explore the request inbox preview. Review outreach using captured fixtures in mock mode, or connect the outreach backend in gateway mode.
4. Review admin actions, audit events, profile and security screens.
5. As teammates finish services, switch to gateway mode and verify each integration separately.

## Deferred backend work

Client request persistence, transaction service, client promotion handover, and provisioning/deployment remain outside this frontend change. No service code or Terraform was changed.

## Validation performed for this change

- TypeScript check and lint passed.
- Outreach now has API contract/helper tests and desktop/mobile browser scenarios; see engagement-outreach.md for the feature validation workflow.
- Demo build passed with feature pages loaded on demand.
- Browser review: Agent and Root Admin navigation, client/new-client pages, request inbox, outreach/campaigns, profile/security, team/invitation/audit pages.
- Browser interactions: NRIC demo completion and mask, partial OCR-only result, failed analysis; role restrictions after switching accounts.
- Local file selection through the browser automation extension was blocked by its file URL permission. The built-in sample image exercised the analysis UI without changing browser permissions.
- Real Cognito, document dev/tester/CRM services, AWS processing and OAuth redirects were not exercised. Existing full browser suite was not run; its original routes/labels require updating.
