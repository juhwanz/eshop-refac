import { ApiError, api, errorMessage } from './api'
import type { QueueState } from './api'

export const customerSlots = ['a', 'b'] as const
export type CustomerSlot = typeof customerSlots[number]

export interface DemoCustomer {
  email: string
  token: string
}

export type DemoCustomers = Record<CustomerSlot, DemoCustomer>

export type OrderOutcome =
  | { kind: 'success'; orderId: number }
  | { kind: 'failure'; message: string; status?: number; code?: string }

const queueTimeoutMs = 20_000

export async function waitForDemoQueue(
  productId: number,
  customers: DemoCustomers,
  report: (slot: CustomerSlot, state: QueueState) => void,
) {
  const signal = AbortSignal.timeout(queueTimeoutMs)
  const joined = await Promise.allSettled(customerSlots.map(async (slot) => {
    const token = customers[slot].token
    let state = await api.joinQueue(productId, token, signal)
    report(slot, state)
    while (state.status === 'WAITING') {
      await new Promise<void>((resolve) => setTimeout(resolve, 500))
      state = await api.queue(productId, token, signal)
      report(slot, state)
    }
    if (state.status !== 'ACTIVE') throw new Error('대기열 입장 권한을 받지 못했어요.')
  }))
  for (const [index, result] of joined.entries()) {
    if (result.status !== 'rejected') continue
    const label = customerSlots[index].toUpperCase()
    const message = result.reason === signal.reason
      ? '입장 권한 확인 시간이 초과됐어요.' : errorMessage(result.reason)
    throw new Error('고객 ' + label + ' · ' + message)
  }
}

export async function submitDemoOrders(
  productId: number,
  customers: DemoCustomers,
  report: (slot: CustomerSlot, result: OrderOutcome) => void,
) {
  const orders = customerSlots.map((slot) => ({
    slot,
    request: { productId, count: 1, key: crypto.randomUUID() },
  }))
  await Promise.all(orders.map(async ({ slot, request }) => {
    const token = customers[slot].token
    try {
      const { orderId } = await api.order(request, token).catch((failure: unknown) => {
        // An ambiguous response can hide a committed order. Reuse its key to recover the result.
        if (failure instanceof ApiError && failure.status < 500) throw failure
        return api.order(request, token)
      })
      report(slot, { kind: 'success', orderId })
    } catch (failure) {
      report(slot, {
        kind: 'failure',
        message: errorMessage(failure),
        status: failure instanceof ApiError ? failure.status : undefined,
        code: failure instanceof ApiError ? failure.code : undefined,
      })
    }
  }))
}
