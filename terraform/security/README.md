# Persistent security

This root owns GuardDuty, CloudTrail and protected audit storage. It has its own encrypted S3 state and remains present when dev is destroyed.

Use **Dev Environment**, target **security**, operation **plan**. Review the successful plan, then launch **apply** on main. Apply uses the selected main commit and generates a fresh saved plan; no SHA input is required. Normal Apply refuses deletions and replacements.

CloudTrail and its bucket retain `prevent_destroy`; bucket cleanup is never automatic. At end of project, a final reviewed change must explicitly unlock protected resources before a successful **destroy-plan** can be reviewed. **destroy** requires main and `destroy-security` confirmation. Retained log versions and data need their own reviewed retention/deletion decision. See [operations and recovery](../architecture-dev.md).
