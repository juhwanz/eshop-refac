import { useState } from 'react'
import type { FormEvent } from 'react'
import { api, errorMessage } from './api'
import type { Product, QueueState } from './api'
import { customerSlots, submitDemoOrders, waitForDemoQueue } from './live-order-demo'
import type { CustomerSlot, DemoCustomers, OrderOutcome } from './live-order-demo'
import { Feedback, Icon } from './ui'

type SlotValues<T> = Partial<Record<CustomerSlot, T>>
type Connection = { product: Product; customers: DemoCustomers }
type Activity = 'connecting' | 'queue' | 'ordering' | 'restoring'

function queueLabel(state?: QueueState) {
  if (state?.status === 'ACTIVE') return '입장 권한 확보'
  if (state?.status === 'WAITING') return state.rank === null ? '대기 중' : '대기 순번 ' + state.rank + '번'
  return '대기열 입장 전'
}

function StockObservation({ label, value }: { label: string; value?: number }) {
  return <div>
    <dt>{label}</dt>
    <dd>
      <span className="demo-stock-bar demo-stock-final" data-revealed={value !== undefined} aria-hidden="true">
        <span style={{ transform: 'scaleX(' + (value === 0 ? 0 : 1) + ')' }} />
      </span>
      <strong>{value === undefined ? '—' : value + '개'}</strong>
    </dd>
  </div>
}

export function LiveOrderDemo() {
  const [connection, setConnection] = useState<Connection>()
  const [activity, setActivity] = useState<Activity>()
  const [queues, setQueues] = useState<SlotValues<QueueState>>({})
  const [outcomes, setOutcomes] = useState<SlotValues<OrderOutcome>>({})
  const [initialStock, setInitialStock] = useState<number>()
  const [finalStock, setFinalStock] = useState<number>()
  const [restoredStock, setRestoredStock] = useState<number>()
  const [cancelled, setCancelled] = useState<CustomerSlot[]>([])
  const [error, setError] = useState('')
  const defaults = new URLSearchParams(window.location.search)

  const wins = customerSlots.filter((slot) => outcomes[slot]?.kind === 'success')
  const hasOpenOrders = wins.some((slot) => !cancelled.includes(slot))
  const expectedResult = wins.length === 1 && finalStock === 0
    && customerSlots.some((slot) => outcomes[slot]?.kind === 'failure' && outcomes[slot].code === 'OUT_OF_STOCK')

  function resetResults() {
    setQueues({})
    setOutcomes({})
    setInitialStock(undefined)
    setFinalStock(undefined)
    setRestoredStock(undefined)
    setCancelled([])
    setError('')
  }

  async function connect(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (activity) return
    const form = event.currentTarget
    const fields = new FormData(form)
    const productId = Number(fields.get('productId'))
    const accountA = { email: String(fields.get('a-email')).trim(), password: String(fields.get('a-password')) }
    const accountB = { email: String(fields.get('b-email')).trim(), password: String(fields.get('b-password')) }
    setError('')
    if (accountA.email.toLowerCase() === accountB.email.toLowerCase()) {
      setError('서로 다른 고객 계정을 입력해 주세요.')
      return
    }

    setActivity('connecting')
    try {
      const product = await api.product(productId)
      if (product.stockQuantity !== 1) throw new Error('재고 1개인 시연용 상품을 선택해 주세요.')
      const [a, b] = await Promise.allSettled([api.login(accountA), api.login(accountB)])
      if (a.status === 'rejected') throw new Error('고객 A · ' + errorMessage(a.reason))
      if (b.status === 'rejected') throw new Error('고객 B · ' + errorMessage(b.reason))
      setConnection({ product, customers: {
        a: { email: accountA.email, token: a.value.accessToken },
        b: { email: accountB.email, token: b.value.accessToken },
      } })
    } catch (failure) {
      setError(errorMessage(failure))
    } finally {
      setActivity(undefined)
    }
  }

  async function run() {
    if (!connection || activity || hasOpenOrders) return
    resetResults()
    setActivity('queue')
    const id = connection.product.id
    try {
      const before = await api.product(id)
      setInitialStock(before.stockQuantity)
      if (before.stockQuantity !== 1) throw new Error('시연을 시작하려면 상품 재고가 1개여야 해요.')
      await waitForDemoQueue(id, connection.customers, (slot, state) => {
        setQueues((current) => ({ ...current, [slot]: state }))
      })
      setActivity('ordering')
      await submitDemoOrders(id, connection.customers, (slot, outcome) => {
        setOutcomes((current) => ({ ...current, [slot]: outcome }))
      })
      setFinalStock((await api.product(id)).stockQuantity)
    } catch (failure) {
      setError(errorMessage(failure))
    } finally {
      setActivity(undefined)
    }
  }

  async function restore() {
    if (!connection || activity || !hasOpenOrders) return
    setActivity('restoring')
    setError('')
    const errors: string[] = []
    for (const slot of wins) {
      const outcome = outcomes[slot]
      if (outcome?.kind !== 'success' || cancelled.includes(slot)) continue
      try {
        await api.cancel(outcome.orderId, connection.customers[slot].token)
        setCancelled((current) => [...current, slot])
      } catch (failure) {
        errors.push('고객 ' + slot.toUpperCase() + ' · ' + errorMessage(failure))
      }
    }
    try {
      setRestoredStock((await api.product(connection.product.id)).stockQuantity)
    } catch (failure) {
      errors.push(errorMessage(failure))
    } finally {
      setError(errors.join(' '))
      setActivity(undefined)
    }
  }

  if (!connection) return <section className="panel live-setup stack" aria-labelledby="live-setup-title">
    <h2 id="live-setup-title">실제 동시 주문</h2>
    <p className="muted">재고 1개인 시연용 상품과 고객 계정 두 개를 연결하세요.</p>
    <form className="stack" onSubmit={connect}>
      <fieldset className="stack form-fields" disabled={!!activity}>
        <label>시연용 상품 번호<input className="live-product-id" name="productId" type="number" min={1}
          defaultValue={defaults.get('demoProduct') ?? ''}
          max={Number.MAX_SAFE_INTEGER} required /></label>
        <div className="live-accounts">
          {customerSlots.map((slot) => <fieldset className="stack live-account" key={slot}>
            <legend>고객 {slot.toUpperCase()}</legend>
            <label>이메일<input name={slot + '-email'} type="email" autoComplete="off"
              defaultValue={defaults.get('demo-' + slot) ?? ''} required /></label>
            <label>비밀번호<input name={slot + '-password'} type="password" autoComplete="off" required /></label>
          </fieldset>)}
        </div>
        <button className="button primary">{activity ? '연결 중…' : '두 계정 연결'}</button>
      </fieldset>
      {error && <Feedback error={error} />}
    </form>
  </section>

  return <section className="stack" aria-labelledby="live-run-title">
    <div className="demo-hero panel">
      <div className="demo-hero-copy">
        <span className="pill positive">실제 API 연결</span>
        <h2 id="live-run-title">{connection.product.name}</h2>
        <p>상품 #{connection.product.id} · 고객 A와 B가 각각 1개씩 주문해요.</p>
      </div>
      <div className="live-actions">
        <button type="button" className="button secondary" disabled={!!activity || hasOpenOrders}
          onClick={() => { setConnection(undefined); resetResults() }}>연결 변경</button>
        <button type="button" className="button primary" disabled={!!activity || hasOpenOrders}
          onClick={() => void run()}>동시 주문 실행</button>
      </div>
    </div>

    <div className="demo-panels">
      <section className="panel demo-panel" aria-labelledby="live-flow-title">
        <h3 id="live-flow-title">두 고객의 주문 요청</h3>
        {customerSlots.map((slot) => {
          const outcome = outcomes[slot]
          return <div className="live-lane" key={slot}>
            <div className="demo-input">
              <span><strong>고객 {slot.toUpperCase()}</strong><small>{connection.customers[slot].email}</small></span>
            </div>
            <div className="demo-wire" data-active={activity === 'ordering' || !!outcome} aria-hidden="true"><span /></div>
            <div className="demo-outcome" data-tone={outcome?.kind ?? 'pending'}>
              <span className="demo-outcome-icon"><Icon name={outcome?.kind === 'success' ? 'check' : outcome ? 'close' : 'clock'} size={17} /></span>
              <span>
                <strong>{outcome?.kind === 'success' ? '주문 #' + outcome.orderId : outcome?.message
                  ?? (activity === 'ordering' ? '주문 응답 대기 중' : queueLabel(queues[slot]))}</strong>
                {outcome?.kind === 'failure' && outcome.status && <small>HTTP {outcome.status} {outcome.code}</small>}
                {cancelled.includes(slot) && <small>취소 완료</small>}
              </span>
            </div>
          </div>
        })}
      </section>
      <section className="panel demo-panel" aria-labelledby="live-stock-title">
        <h3 id="live-stock-title">서버에서 조회한 재고</h3>
        <dl className="demo-stock">
          <StockObservation label="주문 직전" value={initialStock} />
          <StockObservation label="두 요청 종료 후" value={finalStock} />
          {restoredStock !== undefined && <StockObservation label="취소 후" value={restoredStock} />}
        </dl>
        {hasOpenOrders && <button className="button secondary" disabled={!!activity}
          onClick={() => void restore()}>성공한 주문 취소</button>}
      </section>
    </div>
    {error && <Feedback error={error} />}
    <p className="muted" role="status">{activity === 'queue' ? '두 고객의 대기열 입장 권한을 확인하고 있어요.'
      : activity === 'ordering' ? '서버에 주문 요청 두 건을 보냈어요.'
      : activity === 'restoring' ? '성공한 주문을 취소하고 재고를 확인하고 있어요.'
      : expectedResult ? '성공 1건, 재고 부족 1건, 최종 재고 0개를 확인했어요.'
      : finalStock !== undefined ? '두 요청의 응답과 재고 조회 결과가 표시됐어요.'
      : '동시 주문을 실행하면 두 고객의 실제 응답을 볼 수 있어요.'}</p>
  </section>
}
