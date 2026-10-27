# sqs

One encrypted application queue and its dead-letter queue, each retaining messages for fourteen days. The redrive policy permits five attempts and restricts the DLQ to this source queue. The root supplies the name and owns subscriptions and alarms.

See the [documentation](../../../docs/cloud/setup.md#terraform-layout).
