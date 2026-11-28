import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { History, Lock, RefreshCw, ToggleLeft } from 'lucide-react';
import { useEffect, useId, useRef, useState } from 'react';

import { ApiError, flagsApi, type FeatureFlag } from '../api/client';
import { messageFor } from '../api/messages';
import { useSession } from '../session/session';

const DATE = new Intl.DateTimeFormat('vi-VN', {
  hour: '2-digit',
  minute: '2-digit',
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
  timeZone: 'Asia/Ho_Chi_Minh',
});
const when = (iso: string) => DATE.format(new Date(iso));

const MIN_REASON = 3;
const MAX_REASON = 200;

/**
 * Feature flags for the mobile app. Everyone in the console reads them and their history; only an
 * ADMIN switches one, always with a reason, and only from the version on screen (the server
 * refuses a change made from a stale list).
 */
export function FeatureFlagsPage() {
  const session = useSession();
  const isAdmin = session.user?.role === 'ADMIN';
  const queryClient = useQueryClient();
  const flags = useQuery({ queryKey: ['flags'], queryFn: flagsApi.list });
  const history = useQuery({ queryKey: ['flag-changes'], queryFn: flagsApi.history });
  const [pending, setPending] = useState<FeatureFlag | null>(null);
  const [notice, setNotice] = useState<{ tone: 'info' | 'danger'; text: string } | null>(null);

  const reload = () => {
    void queryClient.invalidateQueries({ queryKey: ['flags'] });
    void queryClient.invalidateQueries({ queryKey: ['flag-changes'] });
  };

  const change = useMutation({
    mutationFn: ({ flag, reason }: { flag: FeatureFlag; reason: string }) => flagsApi.change(flag.key, !flag.enabled, flag.version, reason),
    onSuccess: (saved) => {
      setPending(null);
      setNotice({ tone: 'info', text: `Đã ${saved.enabled ? 'bật' : 'tắt'} “${saved.title}”. App nhận thay đổi trong vài giây.` });
      reload();
    },
    onError: (error) => {
      if (error instanceof ApiError && error.code === 'FLAG_VERSION_CONFLICT') {
        setPending(null);
        setNotice({ tone: 'danger', text: messageFor(error) });
        reload();
      }
    },
  });

  const enabledCount = flags.data?.filter((flag) => flag.enabled).length ?? 0;

  return (
    <section aria-labelledby="flags-title">
      <div className="page-header">
        <div>
          <h1 id="flags-title" className="title">
            Feature flags
          </h1>
          <p className="muted">Bật hoặc tắt tạm thời các tính năng của app Secure Shark. Máy chủ chặn tính năng bị tắt, app ẩn phần đó.</p>
        </div>
        {flags.data ? (
          <span className="pill" aria-live="polite">
            {enabledCount}/{flags.data.length} đang bật
          </span>
        ) : null}
      </div>

      {!isAdmin ? (
        <p className="notice notice--info flags__readonly">
          <Lock size={16} aria-hidden="true" /> Chỉ quản trị viên được thay đổi. Bạn đang xem ở chế độ chỉ đọc.
        </p>
      ) : null}
      {notice ? (
        <p className={`notice notice--${notice.tone} flags__notice`} role={notice.tone === 'danger' ? 'alert' : 'status'}>
          {notice.text}
        </p>
      ) : null}

      <div className="card flags">
        {flags.isPending ? (
          <div className="splash splash--inline" role="status">
            <span className="spinner" aria-hidden="true" />
            <span>Đang tải danh sách flag…</span>
          </div>
        ) : flags.isError ? (
          <LoadError error={flags.error} onRetry={() => void flags.refetch()} />
        ) : (
          <ul className="flags__list" aria-label="Danh sách feature flag">
            {flags.data.map((flag) => (
              <li key={flag.key} className="flag">
                <div className="flag__text">
                  <div className="flag__head">
                    <span className="flag__title" id={`flag-${flag.key}`}>
                      {flag.title}
                    </span>
                    <span className={`status status--${flag.enabled ? 'on' : 'off'}`}>{flag.enabled ? 'Đang bật' : 'Đang tắt'}</span>
                  </div>
                  <p className="muted flag__description">{flag.description}</p>
                  <p className="flag__meta">
                    <code>{flag.key}</code>
                    {flag.updatedBy && flag.updatedAt ? ` · Đổi lần cuối ${when(flag.updatedAt)} bởi ${flag.updatedBy}` : ' · Chưa đổi lần nào'}
                  </p>
                </div>
                <button
                  type="button"
                  role="switch"
                  className="switch"
                  aria-checked={flag.enabled}
                  aria-labelledby={`flag-${flag.key}`}
                  disabled={!isAdmin || change.isPending}
                  title={isAdmin ? undefined : 'Chỉ quản trị viên được thay đổi'}
                  onClick={() => {
                    setNotice(null);
                    change.reset();
                    setPending(flag);
                  }}
                >
                  <span className="switch__thumb" aria-hidden="true" />
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>

      <h2 className="section-title">
        <History size={20} aria-hidden="true" /> Lịch sử thay đổi
      </h2>
      <div className="card table-card">
        {history.isPending ? (
          <div className="splash splash--inline" role="status">
            <span className="spinner" aria-hidden="true" />
            <span>Đang tải lịch sử…</span>
          </div>
        ) : history.isError ? (
          <LoadError error={history.error} onRetry={() => void history.refetch()} />
        ) : history.data.length === 0 ? (
          <div className="empty">
            <span className="empty__icon">
              <ToggleLeft size={28} aria-hidden="true" />
            </span>
            <p className="empty__title">Chưa có thay đổi nào</p>
            <p className="muted">Mỗi lần bật hoặc tắt một flag sẽ được ghi lại ở đây, kèm người đổi và lý do.</p>
          </div>
        ) : (
          <table className="table table--cards">
            <caption className="sr-only">Lịch sử thay đổi feature flag, mới nhất trước</caption>
            <thead>
              <tr>
                <th scope="col">Thời gian</th>
                <th scope="col">Flag</th>
                <th scope="col">Thành</th>
                <th scope="col">Lý do</th>
                <th scope="col">Người đổi</th>
              </tr>
            </thead>
            <tbody>
              {history.data.map((entry, index) => (
                <tr key={`${entry.key}-${entry.changedAt}-${index}`}>
                  <td data-label="Thời gian">{when(entry.changedAt)}</td>
                  <td data-label="Flag">{flags.data?.find((flag) => flag.key === entry.key)?.title ?? entry.key}</td>
                  <td data-label="Thành">
                    <span className={`status status--${entry.enabled ? 'on' : 'off'}`}>{entry.enabled ? 'Bật' : 'Tắt'}</span>
                  </td>
                  <td data-label="Lý do" className="table__reason">
                    {entry.reason}
                  </td>
                  <td data-label="Người đổi">{entry.actorEmail}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {pending ? (
        <ConfirmDialog
          flag={pending}
          busy={change.isPending}
          error={change.isError && !(change.error instanceof ApiError && change.error.code === 'FLAG_VERSION_CONFLICT') ? messageFor(change.error) : null}
          onCancel={() => setPending(null)}
          onConfirm={(reason) => change.mutate({ flag: pending, reason })}
        />
      ) : null}
    </section>
  );
}

function LoadError({ error, onRetry }: { error: unknown; onRetry: () => void }) {
  return (
    <div className="empty" role="alert">
      <p className="empty__title">Không tải được dữ liệu</p>
      <p className="muted">{messageFor(error)}</p>
      <button type="button" className="button button--ghost" onClick={onRetry}>
        <RefreshCw size={18} aria-hidden="true" /> Thử lại
      </button>
    </div>
  );
}

/** Confirms a switch and asks why. Escape or Huỷ closes it; focus starts in the reason box. */
function ConfirmDialog({
  flag,
  busy,
  error,
  onCancel,
  onConfirm,
}: {
  flag: FeatureFlag;
  busy: boolean;
  error: string | null;
  onCancel: () => void;
  onConfirm: (reason: string) => void;
}) {
  const ids = { title: useId(), body: useId(), reason: useId(), hint: useId() };
  const [reason, setReason] = useState('');
  const [touched, setTouched] = useState(false);
  const reasonRef = useRef<HTMLTextAreaElement>(null);
  const turningOff = flag.enabled;
  const trimmed = reason.trim();
  const tooShort = trimmed.length < MIN_REASON;

  useEffect(() => {
    reasonRef.current?.focus();
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !busy) onCancel();
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [busy, onCancel]);

  return (
    <div className="dialog-backdrop">
      <div className="card dialog" role="dialog" aria-modal="true" aria-labelledby={ids.title} aria-describedby={ids.body}>
        <h2 id={ids.title} className="dialog__title">
          {turningOff ? 'Tắt' : 'Bật lại'} “{flag.title}”?
        </h2>
        <p id={ids.body} className="muted">
          {turningOff
            ? `${flag.description} Mọi người dùng sẽ bị chặn tính năng này trong vòng vài giây, cho tới khi bật lại.`
            : 'Người dùng sẽ dùng lại được tính năng này trong vòng vài giây.'}
        </p>
        <form
          className="dialog__form"
          onSubmit={(event) => {
            event.preventDefault();
            setTouched(true);
            if (!tooShort) onConfirm(trimmed);
          }}
        >
          <div className="field">
            <label htmlFor={ids.reason}>Lý do (bắt buộc)</label>
            <textarea
              id={ids.reason}
              ref={reasonRef}
              className={`textarea${touched && tooShort ? ' textarea--error' : ''}`}
              rows={3}
              maxLength={MAX_REASON}
              value={reason}
              aria-invalid={touched && tooShort}
              aria-describedby={ids.hint}
              onChange={(event) => setReason(event.target.value)}
            />
            <span id={ids.hint} className={touched && tooShort ? 'field__error' : 'field__hint'}>
              {touched && tooShort ? `Nhập ít nhất ${MIN_REASON} ký tự.` : `Được lưu trong lịch sử. ${trimmed.length}/${MAX_REASON}`}
            </span>
          </div>
          {error ? (
            <p className="notice notice--danger" role="alert">
              {error}
            </p>
          ) : null}
          <div className="dialog__actions">
            <button type="button" className="button button--ghost" onClick={onCancel} disabled={busy}>
              Huỷ
            </button>
            <button type="submit" className={`button ${turningOff ? 'button--danger' : 'button--primary'}`} disabled={busy}>
              {busy ? 'Đang lưu…' : turningOff ? 'Tắt tính năng' : 'Bật tính năng'}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
