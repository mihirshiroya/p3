// @vitest-environment jsdom
import { render } from '@testing-library/react'
import { expect, test, vi } from 'vitest'
import { MemoryRouter } from 'react-router'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import App from './App'

test('displays the support brand', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ok:false, status:401}))
  const page = render(<MemoryRouter><QueryClientProvider client={new QueryClient()}>
    <App />
  </QueryClientProvider></MemoryRouter>)
  expect(await page.findByText('ResolveAI')).toBeTruthy()
  expect(await page.findByRole('button',{name:'Sign in'})).toBeTruthy()
  vi.unstubAllGlobals()
})
