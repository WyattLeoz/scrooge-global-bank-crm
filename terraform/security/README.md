# Persistent security

This root owns GuardDuty, CloudTrail and protected audit storage: the trail's bucket is versioned with Object Lock (governance, 30 days), and only the account root user may change or bypass the retention. It has its own encrypted S3 state and remains present when dev is destroyed.

See the [documentation](../../docs/cloud/setup.md#persistent-resources).
