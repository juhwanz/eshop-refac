import { useCallback, useEffect, useId, useState } from 'react'
import type { FormEvent } from 'react'
import { api, errorMessage } from './api'
import type { Product, Slice } from './api'
import { Feedback, Icon, Stock, useResource, won } from './ui'

export function Catalog({ selected, onSelect, updates, version }: {
  selected: number | null
  onSelect: (id: number) => void
  updates: Record<number, Product>
  version: number
}) {
  const [draft, setDraft] = useState('')
  const [query, setQuery] = useState('')
  const titleId = useId()

  function search(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setQuery(draft.trim())
  }

  return <section className="catalog" aria-labelledby={titleId}>
    <div className="section-heading catalog-heading">
      <h2 id={titleId}>상품 목록</h2>
      {query && <button className="text-button" onClick={() => {
        setDraft('')
        setQuery('')
      }}>검색 초기화</button>}
    </div>
    <form className="search" onSubmit={search}>
      <Icon name="search" />
      <input aria-label="상품 이름" placeholder="상품 이름 검색" value={draft} onChange={(event) => setDraft(event.target.value)} />
      <button className="button secondary">검색</button>
    </form>
    <ProductResults key={query + ':' + version} {...{ query, selected, onSelect, updates }} />
  </section>
}

function ProductResults({ query, selected, onSelect, updates }: {
  query: string
  selected: number | null
  onSelect: (id: number) => void
  updates: Record<number, Product>
}) {
  const load = useCallback((signal: AbortSignal) => api.products(query, undefined, signal), [query])
  const initial = useResource(load)
  const [extraPages, setExtraPages] = useState<Slice<Product>[]>([])
  const [moreError, setMoreError] = useState('')
  const [moreRequest, setMoreRequest] = useState<AbortController | null>(null)
  const products = [...(initial.data?.content ?? []), ...extraPages.flatMap((page) => page.content)]
  const lastPage = extraPages.at(-1) ?? initial.data

  useEffect(() => () => moreRequest?.abort(), [moreRequest])

  async function loadMore() {
    const cursor = products.at(-1)?.id
    if (cursor === undefined || moreRequest) return
    const controller = new AbortController()
    setMoreRequest(controller)
    setMoreError('')
    try {
      const page = await api.products(query, cursor, controller.signal)
      if (!controller.signal.aborted) setExtraPages((pages) => [...pages, page])
    } catch (failure) {
      if (!controller.signal.aborted) setMoreError(errorMessage(failure))
    } finally {
      if (!controller.signal.aborted) setMoreRequest(null)
    }
  }

  if (initial.loading) return <p className="empty" role="status">상품을 불러오는 중…</p>
  if (initial.error) return <Feedback error={initial.error} onRetry={initial.refresh} />
  if (products.length === 0) return <p className="empty">
    {query ? '검색 결과가 없어요.' : '등록된 상품이 없어요.'}
  </p>

  return <>
    <ul className="products">
      {products.map((result) => {
        const product = updates[result.id] ?? result
        return <li key={product.id}>
          <button className="product-card" aria-pressed={selected === product.id} onClick={() => onSelect(product.id)}>
            <span className="product-icon"><Icon name="box" size={27} /></span>
            <span className="product-info"><strong>{product.name}</strong><span>{won(product.price)}</span></span>
            <Stock count={product.stockQuantity} />
          </button>
        </li>
      })}
    </ul>
    {moreError && <Feedback error={moreError} />}
    {lastPage && !lastPage.last && <button className="button secondary more" disabled={!!moreRequest} onClick={loadMore}>
      {moreRequest ? '불러오는 중…' : '상품 더 보기'}
    </button>}
  </>
}
