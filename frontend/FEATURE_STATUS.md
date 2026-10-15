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
| NRIC analysis | Client selection, upload/validation/original preview, submit/poll, OCR fields/text, masked details, scores/mask, success/partial/failure, retry/resume by reference | Real/tester clients provided; normal CRM access check is teammate-owned and missing. Model endpoint/storage/database must exist for real analysis |
| Client requests | Sample inbox/filtering, case detail, review/notes/replacement/decisions, specialist handover | Preview only; no request backend or real case persistence/execution |
| Copilot | Meeting/prep list, start prep, multi-chat history/new/rename/archive, send, context/citations, save/edit/regenerate/approve documents and PDF export | Current backend endpoints wired; live checks pending. Gmail/Calendar use OAuth redirect; Google Docs export is disabled in gateway mode |
| Copilot transactions | Source absence communicated; excluded from new mock context | Transaction integration deferred |
| Outreach | Sample queue/filtering/explanations, clients/detail, interaction recording, campaigns/create/dashboard | Preview only; no outreach backend, no actual messaging or model scoring |
| Deployment configuration | Runtime API/Cognito configuration retained, local proxies, gateway mode required for deployable builds | Hosting/API routing are owned by ongoing infrastructure work |

## Review sequence

1. Sign in as sample Agent, Admin and Root Admin and review the available navigation.
2. Review client creation/edit/verification and account list/create/detail/delete states.
3. Open Client requests, select a client and upload a sample image. Exercise all three preview outcomes and mask display.
4. Explore the request inbox and outreach previews without treating their actions as real service operations.
5. Start client prep, create/rename/archive chats, send a prompt and promote a reply into an editable document.
6. Review admin actions, audit events, profile and security screens.
7. As teammates finish services, switch to gateway/tester modes and verify each integration separately.

## Deferred backend work

Client request persistence, outreach APIs, transaction service, client promotion handover, document-analysis access checks, and provisioning/deployment remain outside this frontend change. No service code or Terraform was changed.

## Validation performed for this change

- TypeScript check and lint passed.
- Four existing outreach rule tests passed.
- Demo build passed with feature pages loaded on demand.
- Browser review: Agent and Root Admin navigation, client/new-client pages, request inbox, outreach/campaigns, profile/security, team/invitation/audit pages.
- Browser interactions: NRIC demo completion and mask, partial OCR-only result, failed analysis; new client prep, brief creation, editing and approval; role restrictions after switching accounts.
- Local file selection through the browser automation extension was blocked by its file URL permission. The built-in sample image exercised the analysis UI without changing browser permissions.
- Real Cognito, document dev/tester/CRM services, AWS processing and OAuth redirects were not exercised. Existing full browser suite was not run; its original routes/labels require updating.
