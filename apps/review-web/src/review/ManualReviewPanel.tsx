import { useEffect, useId, useRef, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ApiError } from '../api/client';
import { reviewApi, type Detail, type ReviewCommand } from '../api/review';
import { messageFor } from '../api/messages';
import { useSession } from '../session/session';
import { statusText, when } from './ReviewComponents';

export const REVIEW_ACTIONS: Record<string, string> = {
  APPROVE: 'Cho khách xác nhận lại', CANCEL: 'Huỷ lệnh chuyển', REJECT: 'Từ chối yêu cầu cũ',
};
export function ManualReviewPanel({ data, onRefresh }: { data: Detail; onRefresh: () => void }) {
  const session = useSession();
  const cache = useQueryClient();
  const ids = useId();
  const [action, setAction] = useState('APPROVE');
  const [reason, setReason] = useState('');
  const [confirmed, setConfirmed] = useState(false);
  const [attempted, setAttempted] = useState(false);
  const [saved, setSaved] = useState(false);
  // An uncertain transport result must retry the exact command, even after a poll.
  const prepared = useRef<ReviewCommand | null>(null);
  const mutation = useMutation({
    mutationFn: (command: ReviewCommand) => reviewApi.decide(data.current.id, command),
    retry: false,
    onSuccess: () => {
      prepared.current=null; setSaved(true); setAttempted(false); setReason(''); setConfirmed(false);
      void cache.invalidateQueries({queryKey:['review']}); onRefresh();
    },
    onError: error => {
      if (error instanceof ApiError && [403,409].includes(error.status)) {
        prepared.current=null; setConfirmed(false);
        void cache.invalidateQueries({queryKey:['review']}); onRefresh();
      }
    },
  });
  const reset = () => { prepared.current=null; setSaved(false); setConfirmed(false); mutation.reset(); };
  const invalidReason = reason.trim().length < 10 || reason.trim().length > 500;
  const isAdmin = session.user?.role === 'ADMIN';
  const canChange = data.current.status === 'HELD' && !!data.current.expiresAt && Date.now() < Date.parse(data.current.expiresAt);
  const history=data.manualReview?.history ?? [];
  const latest=data.manualReview?.latest;
  useEffect(() => {
    // Keep drafts, but require reading and confirming a newly observed decision.
    // An uncertain command retains its original payload for explicit replay.
    if (!prepared.current) setConfirmed(false);
  }, [latest?.id, data.current.version, data.current.status]);
  return <div className="card review-panel review-appeal">
    <div className="review-panel-head"><h2>Xử lý lệnh đang giữ</h2><span className="pill">{statusText(data.current.status)}</span></div>
    <p className="muted review-small">Admin chủ động kiểm tra hồ sơ. Với lệnh đang giữ, tiền chưa bị trừ. Khách không cần gửi yêu cầu; admin không chuyển tiền thay khách.</p>
    {!canChange && <p className="notice">Lệnh đã kết thúc hoặc hết hạn. Không thể gỡ giữ, gia hạn hay thay đổi trạng thái cuối cùng.</p>}
    {canChange && !isAdmin && <p className="notice">Chỉ quản trị viên được cấp quyền mới có thể quyết định. Bạn có thể đọc hồ sơ và lịch sử.</p>}
    {canChange && isAdmin && <form className="review-decision" onSubmit={event => {
      event.preventDefault(); setAttempted(true);
      if (!invalidReason && confirmed && !mutation.isPending) {
        prepared.current ??= {commandId:crypto.randomUUID(), expectedVersion:data.current.version,
          expectedDecisionId:latest?.id ?? null, action, reason:reason.trim()};
        mutation.mutate(prepared.current);
      }
    }}>
      <div className="field"><label htmlFor={ids+'-action'}>Quyết định xử lý</label>
        <select id={ids+'-action'} value={action} disabled={mutation.isPending} onChange={event=>{setAction(event.target.value);reset();}}>
          {['APPROVE','CANCEL'].map(key=><option key={key} value={key}>{REVIEW_ACTIONS[key]}</option>)}
        </select>
      </div>
      <p className="muted review-small">{action==='APPROVE'
        ? 'Cho phép khách xác nhận bằng PIN trong tối đa 5 phút, không vượt hạn giữ lệnh. Giữ nguyên kết quả AI.'
        : 'Huỷ lệnh này. Tiền chưa bị trừ nên không phát sinh hoàn tiền. Khách cần tạo lệnh mới nếu muốn chuyển tiếp.'}</p>
      <div className="field"><label htmlFor={ids+'-reason'}>Lý do xử lý</label>
        <textarea id={ids+'-reason'} className="textarea" maxLength={500} value={reason} disabled={mutation.isPending}
          aria-invalid={attempted&&invalidReason} aria-describedby={ids+'-hint'}
          onChange={event=>{setReason(event.target.value);reset();}} />
        <span id={ids+'-hint'} className={attempted&&invalidReason?'field__error':'field__hint'}>
          {attempted&&invalidReason?'Nhập lý do từ 10 đến 500 ký tự.':'Được lưu vào lịch sử kiểm tra. '+reason.trim().length+'/500'}</span>
      </div>
      <label className="review-confirm"><input type="checkbox" checked={confirmed} disabled={mutation.isPending}
        onChange={event=>setConfirmed(event.target.checked)} />Tôi đã đọc hồ sơ và xác nhận quyết định này</label>
      {attempted&&!confirmed&&<p className="field__error">Xác nhận quyết định trước khi lưu.</p>}
      <button className={'button '+(action==='CANCEL'?'button--danger':'button--primary')} disabled={mutation.isPending}>
        {mutation.isPending?'Đang lưu…':'Lưu quyết định'}</button>
    </form>}
    {saved && <p role="status" className="notice">Đã lưu quyết định vào lịch sử. Khách vẫn tự xác nhận bằng PIN nếu được gỡ giữ.</p>}
    {mutation.isError && <p role="alert" className="notice notice--danger">{messageFor(mutation.error)} Tải lại để kiểm tra kết quả; gửi lại nguyên quyết định sẽ không thực hiện hai lần.</p>}
    <h3>Lịch sử xử lý</h3>
    {history.length===0 ? <p className="muted">Chưa có quyết định của admin cho lệnh này.</p>
      : <ol className="review-transcript" aria-label="Lịch sử xử lý">{history.map(item=><li key={item.id}>
        <h4>{REVIEW_ACTIONS[item.action] ?? item.action}</h4><p className="review-note">{item.reason}</p>
        <dl className="review-facts">
          <div><dt>Người xử lý</dt><dd>{item.actorId ?? 'Tài khoản không còn tồn tại'}</dd></div>
          <div><dt>Thời gian</dt><dd>{when(item.decidedAt)}</dd></div>
          <div><dt>Trạng thái trước / sau</dt><dd>{statusText(item.beforeStatus)} / {statusText(item.afterStatus)}</dd></div>
          {item.approvalExpiresAt && <div><dt>Hạn xác nhận lại</dt><dd>{when(item.approvalExpiresAt)}. Khách vẫn cần PIN, số dư đủ và lệnh còn hiệu lực.</dd></div>}
          {item.provenance==='LEGACY' && <div><dt>Nguồn lịch sử</dt><dd>Quyết định đã lưu từ quy trình trước</dd></div>}
        </dl>
      </li>)}</ol>}
    {data.manualReview?.hasMore && <p className="muted">Hiển thị 20 quyết định mới nhất. Lịch sử cũ vẫn được lưu trong hệ thống.</p>}
  </div>;
}
