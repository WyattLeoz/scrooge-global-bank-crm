export type RuntimeConfig = {
  apiBaseUrl: string
  awsRegion: string
  cognitoClientId: string
  cognitoUserPoolId: string
  environment: string
}

const fallbackConfig: RuntimeConfig = {
  apiBaseUrl: '/api',
  awsRegion: 'ap-southeast-1',
  cognitoClientId: '',
  cognitoUserPoolId: '',
  environment: 'local',
}

export async function loadRuntimeConfig(): Promise<RuntimeConfig> {
  try {
    const response = await fetch('/runtime-config.json', { cache: 'no-store' })
    if (!response.ok) return fallbackConfig
    return { ...fallbackConfig, ...(await response.json()) }
  } catch {
    return fallbackConfig
  }
}
