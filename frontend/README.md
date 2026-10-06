# Frontend

Temporary React, TypeScript, and Vite frontend used to establish the delivery pipeline.

```powershell
npm install
npm run lint
npm run build
npm run dev
```

Production builds are immutable and must not contain environment-specific Cognito or API identifiers. The application loads `/runtime-config.json` at startup. The disposable environment replaces that file with values from its Terraform outputs.
