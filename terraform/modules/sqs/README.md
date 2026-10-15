# sqs

One encrypted application queue and its dead-letter queue, each retaining messages for fourteen days. The redrive policy permits five attempts and restricts the DLQ to this source queue. The root supplies the name and owns subscriptions and alarms.

This child module shares its caller's state and has no backend or provider configuration. See `variables.tf` for typed inputs and `outputs.tf` for focused outputs. Resource settings and names preserve the existing dev configuration.
