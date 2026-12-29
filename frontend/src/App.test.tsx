// @vitest-environment jsdom
import { render } from '@testing-library/react'
import { expect, test } from 'vitest'
import { MemoryRouter } from 'react-router'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import App from './App'

test('displays the support brand', () => {
  const page = render(<MemoryRouter><QueryClientProvider client={new QueryClient()}>
    <App />
  </QueryClientProvider></MemoryRouter>)
  expect(page.getByText('ResolveAI')).toBeTruthy()
})
