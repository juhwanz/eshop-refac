import { useEffect, useState } from 'react'
import { AvailabilityReplay } from './AvailabilityReplay'
import { LiveOrderDemo } from './LiveOrderDemo'
import { Icon } from './ui'
import './backend-demo.css'

const testSource = 'https://github.com/juhwanz/eshop-refac/blob/855c5e50a85cac337d51dd7e72acf5b390195721/src/test/java/com/project/eshop_refact/integration/'

const scenarios = {
  idempotency: {
    kind: 'order',
    label: '중복 주문 방지',
    icon: 'receipt',
    summary: '같은 주문 키로 요청 10건',
    title: '같은 주문을 동시에 보내면?',
    setup: '한 고객이 같은 상품과 수량을 같은 Idempotency-Key로 주문합니다.',
    requestCount: 10,
    outcomes: [
      { label: '첫 응답', result: '주문 A', count: 1, tone: 'success' },
      { label: '나머지 응답', result: '주문 A', count: 9, tone: 'replayed' },
    ],
    created: 1,
    initialStock: 1,
    finalStock: 0,
    result: '모든 응답의 주문 번호가 같아요. 재고는 한 번 차감됐어요.',
    source: 'OrderDurableIdempotencyIntegrationTest.java#L117',
  },
  stock: {
    kind: 'order',
    label: '동시 주문',
    icon: 'box',
    summary: '재고 40개에 주문 45건',
    title: '남은 재고보다 많은 주문이 몰리면?',
    setup: '고객 45명이 재고 40개인 같은 상품을 각각 1개씩 주문합니다.',
    requestCount: 45,
    outcomes: [
      { label: '성공', result: '주문 성공', count: 40, tone: 'success' },
      { label: '실패', result: '주문 실패', count: 5, tone: 'failure' },
    ],
    created: 40,
    initialStock: 40,
    finalStock: 0,
    result: '주문 성공 건수가 시작 재고를 초과하지 않았어요.',
    source: 'OrderConcurrencyIntegrationTest.java#L53',
  },
  availability: {
    kind: 'availability',
    label: '조회 가용성',
    icon: 'search',
    summary: 'DB 커넥션 5개에 조회 20건',
    title: '주문이 밀려도 상품을 조회할 수 있을까?',
    setup: 'DB 커넥션 풀을 5개로 제한한 통합 테스트에서 상품 조회 20건의 결과를 비교합니다.',
    result: '커넥션을 모두 점유한 경우 20건이 실패했고, Redis 락을 트랜잭션 밖에서 기다린 경우 20건이 모두 성공했어요.',
    source: 'OrderAvailabilityIntegrationTest.java#L70',
  },
} as const

type Scenario = keyof typeof scenarios

const orderSteps = ['요청 준비', '주문 요청', '응답 확인', '재고 확인']
const availabilitySteps = ['비교 준비', '락 상태', '상품 조회', '결과 확인']

export function BackendDemo() {
  const [live, setLive] = useState(() => new URLSearchParams(window.location.search).get('demoMode') === 'live')

  return <div className="backend-demo">
    <div className="demo-switches demo-modes" role="group" aria-label="시연 방식">
      <button className="button secondary demo-switch" aria-pressed={!live}
        onClick={() => setLive(false)}>테스트 결과 재생</button>
      <button className="button secondary demo-switch" aria-pressed={live}
        onClick={() => setLive(true)}>실제 동시 주문</button>
    </div>
    <div hidden={live}><ReplayDemo /></div>
    <div hidden={!live}><LiveOrderDemo /></div>
  </div>
}

function ReplayDemo() {
  const [selected, setSelected] = useState<Scenario>('idempotency')
  const [step, setStep] = useState(0)
  const scenario = scenarios[selected]
  const steps = scenario.kind === 'availability' ? availabilitySteps : orderSteps
  const finished = step === steps.length - 1
  const playing = step > 0 && !finished
  const showResponses = step >= 2
  const showStock = finished

  useEffect(() => {
    if (!playing) return
    const timer = window.setTimeout(() => setStep(step + 1), step === 1 ? 850 : 1050)
    return () => window.clearTimeout(timer)
  }, [playing, step])

  function play() {
    setStep(window.matchMedia('(prefers-reduced-motion: reduce)').matches ? steps.length - 1 : 1)
  }

  return <section className="backend-demo" aria-label="통합 테스트 결과 재생">
    <div className="demo-choices" role="group" aria-label="시나리오">
      {(Object.keys(scenarios) as Scenario[]).map((id) => <button key={id}
        className="demo-choice" aria-pressed={id === selected} onClick={() => {
          if (id !== selected) {
            setSelected(id)
            setStep(0)
          }
        }}>
        <span className="demo-choice-icon"><Icon name={scenarios[id].icon} size={19} /></span>
        <span className="demo-choice-copy"><strong>{scenarios[id].label}</strong><small>{scenarios[id].summary}</small></span>
      </button>)}
    </div>

    <div className="demo-hero demo-replay-hero panel">
      <div className="demo-hero-copy">
        <span className="pill positive">통합 테스트 결과 재생</span>
        <h2>{scenario.title}</h2>
        <p>{scenario.setup}</p>
      </div>
      <button className="button primary demo-play" onClick={play} disabled={playing}>
        <span className="play-mark" aria-hidden="true" />
        {playing ? '재생 중…' : finished ? '다시 재생' : '시연 시작'}
      </button>
    </div>

    <ol className="demo-steps" aria-label="재생 단계">
      {steps.map((text, index) => <li key={text} aria-current={index === step ? 'step' : undefined}
        className={index <= step ? 'demo-step revealed' : 'demo-step'}>
        <span className="demo-step-dot" aria-hidden="true" />{text}
      </li>)}
    </ol>

    {scenario.kind === 'availability' ? <AvailabilityReplay step={step} /> : <div className="demo-panels">
      <section className="demo-panel panel" aria-labelledby="demo-requests-title">
        <h2 id="demo-requests-title">요청 흐름</h2>
        <div className="demo-flow">
          <div className="demo-input">
            <span className="product-icon"><Icon name="bag" size={21} /></span>
            <span><strong>주문 요청</strong><small>{selected === 'idempotency' ? '동일한 Idempotency-Key' : '같은 상품 · 다른 고객'}</small></span>
            <strong className="demo-flow-number">{scenario.requestCount}건</strong>
          </div>
          <div className="demo-wire" data-active={step > 0} aria-hidden="true"><span /></div>
          <div className="demo-outcomes">
            {scenario.outcomes.map((outcome) => <div key={outcome.label} className="demo-outcome"
              data-tone={showResponses ? outcome.tone : 'pending'}>
              <span className="demo-outcome-icon"><Icon name={!showResponses ? 'clock'
                : outcome.tone === 'failure' ? 'close' : 'check'} size={17} /></span>
              <span><strong>{showResponses ? outcome.result : '응답 대기'}</strong>
                {showResponses && selected === 'idempotency' && <small>{outcome.label}</small>}
              </span>
              <strong className="demo-flow-number">{showResponses ? outcome.count + '건' : '—'}</strong>
            </div>)}
          </div>
        </div>
      </section>

      <section className="demo-panel panel" aria-labelledby="demo-stock-title">
        <h2 id="demo-stock-title">재고와 주문</h2>
        <dl className="demo-stock">
          <div>
            <dt>시작 재고</dt>
            <dd><span className="demo-stock-bar" aria-hidden="true"><span /></span><strong>{scenario.initialStock}개</strong></dd>
          </div>
          <div>
            <dt>최종 재고</dt>
            <dd><span className="demo-stock-bar demo-stock-final" data-revealed={showStock} aria-hidden="true">
              <span style={{ transform: 'scaleX(' + (showStock ? scenario.finalStock / scenario.initialStock : 1) + ')' }} />
            </span><strong>{showStock ? scenario.finalStock + '개' : '—'}</strong></dd>
          </div>
        </dl>
        <div className="demo-created"><span>생성된 주문</span><strong>{showStock ? scenario.created + '건' : '—'}</strong></div>
      </section>
    </div>}

    <div className="demo-footer" data-finished={finished}>
      <p role="status">{finished ? scenario.result : playing ? steps[step] + ' 중' : '시연을 시작하면 결과를 순서대로 볼 수 있어요.'}</p>
      <a href={testSource + scenario.source} target="_blank" rel="noreferrer">검증 테스트 코드<span className="demo-sr-only"> (새 탭)</span></a>
    </div>
    {selected === 'idempotency' && <details className="panel backend-note">
      <summary>Redis에 주문 응답을 저장하지 못하면?</summary>
      <p>주문이 DB에 커밋된 뒤 Redis 응답 저장이 실패해도, 같은 키로 재요청하면 DB에서 기존 주문 번호를 복구해요.</p>
      <a href={testSource + 'OrderDurableIdempotencyIntegrationTest.java#L178'} target="_blank"
        rel="noreferrer">주문 복구 테스트 코드<span className="demo-sr-only"> (새 탭)</span></a>
    </details>}
  </section>
}
