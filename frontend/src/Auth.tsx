import { useState } from 'react'
import type { FormEvent } from 'react'
import { api, errorMessage } from './api'
import { Feedback, Icon } from './ui'

export interface Session {
  email: string
  token: string
  canManageProducts: boolean
}

function hasAdminClaim(token: string) {
  try {
    const payload = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')
    const claims = JSON.parse(atob(payload))
    return claims?.auth === 'ADMIN'
  } catch {
    return false
  }
}

export function Auth({ onLogin, onClose }: {
  onLogin: (session: Session) => void
  onClose: () => void
}) {
  const [signup, setSignup] = useState(false)
  const [email, setEmail] = useState('')
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [busy, setBusy] = useState(false)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    const values = new FormData(form)
    const credentials = { email: email.trim(), password: String(values.get('password')) }
    setBusy(true)
    setError('')
    setNotice('')
    try {
      if (signup) {
        await api.signup({ ...credentials, username: String(values.get('username')).trim() })
        setSignup(false)
        setNotice('회원가입이 완료됐어요. 이제 로그인할 수 있어요.')
        form.reset()
      } else {
        const { accessToken } = await api.login(credentials)
        onLogin({
          email: credentials.email,
          token: accessToken,
          canManageProducts: hasAdminClaim(accessToken),
        })
      }
    } catch (failure) {
      setError(errorMessage(failure))
    } finally {
      setBusy(false)
    }
  }

  return <section className="panel auth" aria-labelledby="auth-title">
    <div className="section-heading">
      <h2 id="auth-title">{signup ? '회원가입' : '로그인'}</h2>
      <button className="icon-button" aria-label="로그인 닫기" onClick={onClose} disabled={busy}><Icon name="close" /></button>
    </div>
    <form className="stack" onSubmit={submit}>
      <label>이메일<input required type="email" value={email} onChange={(event) => setEmail(event.target.value)} autoComplete="email" /></label>
      {signup && <label>이름<input required name="username" minLength={2} maxLength={10} autoComplete="nickname" /></label>}
      <label>비밀번호<input required name="password" type="password"
        autoComplete={signup ? 'new-password' : 'current-password'} minLength={signup ? 8 : undefined} /></label>
      {signup && <p className="muted small">8자 이상, 영문·숫자·특수문자(@$!%*#?&)를 포함해 주세요.</p>}
      {error && <Feedback error={error} />}
      {notice && <p role="status" className="notice">{notice}</p>}
      <button className="button primary" disabled={busy}>{busy ? '처리 중…' : signup ? '가입하기' : '로그인'}</button>
    </form>
    <button className="text-button" disabled={busy} onClick={() => {
      setSignup(!signup)
      setError('')
      setNotice('')
    }}>{signup ? '로그인으로 돌아가기' : '계정이 없나요? 회원가입'}</button>
  </section>
}
