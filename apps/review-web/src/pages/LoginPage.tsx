import { useMutation } from '@tanstack/react-query';
import { Eye, EyeOff, Lock, Mail } from 'lucide-react';
import { useId, useState, type FormEvent } from 'react';
import { Navigate } from 'react-router';

import { messageFor } from '../api/messages';
import logo from '../components/shark-hero.png';
import { signIn, useSession } from '../session/session';

const EMAIL = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;

/** A single centred sign-in card on the page background. */
export function LoginPage() {
  const session = useSession();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [errors, setErrors] = useState<{ email?: string; password?: string }>({});
  const ids = { email: useId(), password: useId(), emailError: useId(), passwordError: useId() };
  const login = useMutation({ mutationFn: () => signIn(email.trim().toLowerCase(), password) });

  if (session.status === 'signedIn') return <Navigate to="/transfers" replace />;

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const next: typeof errors = {};
    if (!EMAIL.test(email.trim())) next.email = 'Nhập email hợp lệ.';
    if (!password) next.password = 'Nhập mật khẩu.';
    setErrors(next);
    if (Object.keys(next).length === 0) login.mutate();
  };

  const failure = login.error ? messageFor(login.error) : null;

  return (
    <main className="login">
      <form className="card login__card" onSubmit={submit} noValidate aria-labelledby="login-title">
        <div className="login__brand">
          <img src={logo} alt="" className="login__logo" />
          <span className="login__product">Secure Shark</span>
        </div>
        <h1 id="login-title" className="title">
          Đăng nhập
        </h1>
        {session.notice && !failure ? (
          <p className="notice notice--info" role="status">
            {session.notice}
          </p>
        ) : null}
        {failure ? (
          <p className="notice notice--danger" role="alert">
            {failure}
          </p>
        ) : null}
        <div className="field">
          <label htmlFor={ids.email}>Email</label>
          <div className={`input${errors.email ? ' input--error' : ''}`}>
            <Mail size={18} aria-hidden="true" />
            <input
              id={ids.email}
              type="email"
              autoComplete="username"
              placeholder="ban@example.com"
              value={email}
              onChange={(event) => setEmail(event.target.value)}
              aria-invalid={Boolean(errors.email)}
              aria-describedby={errors.email ? ids.emailError : undefined}
              autoFocus
            />
          </div>
          {errors.email ? (
            <p id={ids.emailError} className="field__error">
              {errors.email}
            </p>
          ) : null}
        </div>
        <div className="field">
          <label htmlFor={ids.password}>Mật khẩu</label>
          <div className={`input${errors.password ? ' input--error' : ''}`}>
            <Lock size={18} aria-hidden="true" />
            <input
              id={ids.password}
              type={showPassword ? 'text' : 'password'}
              autoComplete="current-password"
              placeholder="Nhập mật khẩu"
              value={password}
              onChange={(event) => setPassword(event.target.value)}
              aria-invalid={Boolean(errors.password)}
              aria-describedby={errors.password ? ids.passwordError : undefined}
            />
            <button
              type="button"
              className="icon-button"
              aria-label={showPassword ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
              onClick={() => setShowPassword((value) => !value)}
            >
              {showPassword ? <EyeOff size={18} /> : <Eye size={18} />}
            </button>
          </div>
          {errors.password ? (
            <p id={ids.passwordError} className="field__error">
              {errors.password}
            </p>
          ) : null}
        </div>
        <button type="submit" className="button button--primary button--block" disabled={login.isPending}>
          {login.isPending ? 'Đang đăng nhập…' : 'Đăng nhập'}
        </button>
      </form>
    </main>
  );
}
