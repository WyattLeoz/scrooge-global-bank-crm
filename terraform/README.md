# Terraform

All AWS infrastructure for this project belongs here.

```text
terraform/
├── bootstrap/          # Terraform state and other setup prerequisites
├── environments/
│   ├── dev/            # Development root configuration
│   └── prod/           # Production root configuration
└── modules/            # Reusable Terraform modules
```

Do not place Terraform inside `services/`. The final infrastructure design is still being planned, so do not create modules or resources without agreement from the team.

