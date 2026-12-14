import { defineConfig } from '@playwright/test'
import fs from 'fs'

const localChrome = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
const useLocalChromeChannel = !process.env.CI && fs.existsSync(localChrome)

export default defineConfig({
  testDir: './tests/e2e',
  timeout: 30_000,
  retries: process.env.CI ? 1 : 0,
  use: {
    baseURL: 'http://127.0.0.1:4173',
    headless: true,
    ...(useLocalChromeChannel ? { channel: 'chrome' } : {})
  },
  projects: [
    {
      name: useLocalChromeChannel ? 'chrome' : 'chromium',
      use: {
        browserName: 'chromium',
        ...(useLocalChromeChannel ? { channel: 'chrome' } : {})
      }
    }
  ],
  webServer: {
    command: 'npx vite --port 4173 --strictPort',
    url: 'http://127.0.0.1:4173',
    reuseExistingServer: !process.env.CI,
    timeout: 45_000
  }
})
