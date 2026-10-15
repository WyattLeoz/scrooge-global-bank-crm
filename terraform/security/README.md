# Persistent security

This root owns GuardDuty, CloudTrail and protected audit storage. It has its own encrypted S3 state and remains present when dev is destroyed.

Use **Dev Environment**, target **security**, operation **plan**. Review the successful plan, then launch **apply** at the same commit with the full SHA in `reviewed_commit`. Normal Apply refuses deletions and replacements.

CloudTrail and its bucket retain `prevent_destroy`; bucket cleanup is never automatic. At end of project, a final reviewed change must explicitly unlock protected resources before a successful **destroy-plan** can be reviewed. **destroy** requires that commit SHA and `destroy-security` confirmation. Retained log versions and data need their own reviewed retention/deletion decision. See [operations and recovery](../architecture-dev.md).
