import type { RuntimeConfig } from './runtime-config'
import './App.css'

function App({ config }: { config: RuntimeConfig }) {
  return (
    <main>
      <p className="eyebrow">Scrooge CRM</p>
      <h1>Frontend delivery pipeline ready</h1>
      <p>
        This temporary React application proves that an immutable build can be
        published before the disposable AWS environment exists.
      </p>
      <dl>
        <div>
          <dt>Environment</dt>
          <dd>{config.environment}</dd>
        </div>
        <div>
          <dt>API</dt>
          <dd>{config.apiBaseUrl}</dd>
        </div>
      </dl>
      <p className="note">
        Cognito and API values are loaded from <code>/runtime-config.json</code>,
        not compiled into this build.
      </p>
    </main>
  )
}

export default App
