import { expect, test, vi } from 'vitest'
import { consumeEvents } from './stream'

test('decodes split UTF-8, heartbeat, repeated token and refresh event frames', async () => {
  const payload = ': heartbeat\r\n\r\nevent: token\r\ndata: {"seq":2,"text":"₹"}\r\n\r\nevent:token\ndata:{"seq":2,"text":" 50"}\n\ndata:refresh\n\n'
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const byte of new TextEncoder().encode(payload)) controller.enqueue(Uint8Array.of(byte))
      controller.close()
    }
  })
  const token = vi.fn(), refresh = vi.fn()
  await consumeEvents(stream,token,refresh)
  expect(token.mock.calls).toEqual([[{seq:2,text:'₹'}],[{seq:2,text:' 50'}]])
  expect(refresh).toHaveBeenCalledOnce()
})
