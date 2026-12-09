import { Icon } from './ui'

const connectionSlots = 5
const reads = 20

const cases = [
  {
    title: 'DB 트랜잭션 안에서 락을 잡은 경우',
    description: '테스트에서 비관적 락을 잡은 트랜잭션 5개를 유지해 커넥션 풀을 모두 사용합니다.',
    poolStatus: '락을 보유한 트랜잭션이 5개 점유',
    result: '조회 실패',
    tone: 'failure',
  },
  {
    title: 'DB 트랜잭션 밖에서 Redis 락을 기다리는 경우',
    description: '주문은 상품 락을 얻은 뒤 DB 트랜잭션에 들어갑니다.',
    poolStatus: '락을 기다리는 주문의 DB 커넥션 점유 0개',
    result: '조회 성공',
    tone: 'success',
  },
] as const

export function AvailabilityReplay({ step }: { step: number }) {
  return <div className="demo-panels availability-panels">
    {cases.map((item) => <section className="panel demo-panel availability-panel" key={item.tone}>
      <div className="availability-header">
        <h3>{item.title}</h3>
        <p className="muted small">{item.description}</p>
      </div>
      <div className="availability-pool">
        <div className="section-heading">
          <span className="small">DB 커넥션 풀</span>
          <strong className="small">{connectionSlots}개</strong>
        </div>
        <div className="availability-slots" data-held={step >= 1 && item.tone === 'failure'} aria-hidden="true">
          {Array.from({ length: connectionSlots }, (_, index) => <span key={index} />)}
        </div>
        <p className="muted small">{step >= 1 ? item.poolStatus : '락 상태 확인 대기'}</p>
      </div>
      <div className="demo-wire availability-wire" data-active={step >= 2} aria-hidden="true"><span /></div>
      <div className="section-heading">
        <span className="small">상품 조회 요청</span>
        <strong className="small">{reads}건</strong>
      </div>
      <div className="availability-reads" data-tone={step === 3 ? item.tone : step === 2 ? 'sending' : 'pending'}
        aria-hidden="true">
        {Array.from({ length: reads }, (_, index) => <span key={index}
          style={{ transitionDelay: step >= 2 ? index * 16 + 'ms' : '0ms' }} />)}
      </div>
      <div className="demo-outcome availability-result" data-tone={step === 3 ? item.tone : 'pending'}>
        <span className="demo-outcome-icon"><Icon name={step !== 3 ? 'clock' : item.tone === 'success' ? 'check' : 'close'} size={17} /></span>
        <strong>{step === 3 ? item.result : '결과 대기'}</strong>
        <strong className="demo-flow-number">{step === 3 ? reads + '/' + reads + '건' : '—'}</strong>
      </div>
    </section>)}
  </div>
}
