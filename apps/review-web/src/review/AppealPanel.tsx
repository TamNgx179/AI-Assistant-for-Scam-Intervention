import { useId, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ApiError } from '../api/client';
import { reviewApi, type Appeal } from '../api/review';
import { messageFor } from '../api/messages';
import { useSession } from '../session/session';
import { statusText, when } from './ReviewComponents';

export const APPEAL_ACTIONS: Record<string, string> = {
  APPROVE: 'Cho khách xác nhận lại', CANCEL: 'Huỷ lệnh chuyển', REJECT: 'Không chấp nhận yêu cầu',
};
export function AppealPanel({ appeal, version, onRefresh }: { appeal: Appeal | null; version: number; onRefresh: () => void }) {
  const session = useSession();
  const cache = useQueryClient();
  const ids = useId();
  const [action, setAction] = useState('APPROVE');
  const [reason, setReason] = useState('');
  const [confirmed, setConfirmed] = useState(false);
  const [attempted, setAttempted] = useState(false);
  const [saved, setSaved] = useState(false);
  const mutation = useMutation({
    mutationFn: () => reviewApi.decideAppeal(appeal!.transferId, { appealId: appeal!.id, expectedVersion: version, action, reason: reason.trim() }),
    retry: false,
    onSuccess: () => { setSaved(true); setAttempted(false); setReason(''); setConfirmed(false); void cache.invalidateQueries({queryKey:['review']}); onRefresh(); },
    onError: error => {
      if (error instanceof ApiError && [403,409].includes(error.status)) {
        void cache.invalidateQueries({queryKey:['review']}); onRefresh();
      }
    },
  });
  const invalidReason = reason.trim().length < 10 || reason.trim().length > 500;
  const pending = appeal?.status === 'PENDING';
  const isAdmin = session.user?.role === 'ADMIN';
  const canChange = appeal?.currentStatus === 'HELD' && !!appeal.holdExpiresAt && Date.now() < Date.parse(appeal.holdExpiresAt);
  const enabled = !mutation.isPending && !saved;
  return <div className="card review-panel review-appeal">
    <div className="review-panel-head"><h2>Yêu cầu xem xét</h2>{appeal && <span className="pill">{pending ? 'Chờ xử lý' : 'Đã xử lý'}</span>}</div>
    {!appeal ? <p className="muted">Khách chưa gửi yêu cầu xem xét cho lệnh này.</p> : <>
      <p className="muted review-small">Khách gửi lúc {when(appeal.requestedAt)}. Khi lệnh còn đang giữ, tiền chưa bị trừ. Admin không chuyển tiền thay khách.</p>
      <p className="review-note">{appeal.reason}</p>
      {!pending && <dl className="review-facts">
        <div><dt>Quyết định</dt><dd>{APPEAL_ACTIONS[appeal.action ?? ''] ?? 'Đã xử lý'}</dd></div>
        <div><dt>Phản hồi cho khách</dt><dd>{appeal.decisionReason}</dd></div>
        <div><dt>Người xử lý</dt><dd>{appeal.actorId ?? 'Tài khoản không còn tồn tại'}</dd></div>
        <div><dt>Thời gian</dt><dd>{when(appeal.decidedAt)}</dd></div>
        <div><dt>Trạng thái trước / sau</dt><dd>{statusText(appeal.beforeStatus ?? '')} / {statusText(appeal.afterStatus ?? '')}</dd></div>
        {appeal.approvalExpiresAt && <div><dt>Hạn xác nhận lại</dt><dd>{when(appeal.approvalExpiresAt)}. Khách vẫn cần PIN và số dư đủ; lệnh phải còn hiệu lực.</dd></div>}
      </dl>}
      {pending && !isAdmin && <p className="notice">Chỉ quản trị viên được cấp quyền mới có thể quyết định. Bạn có thể đọc hồ sơ để hỗ trợ xem xét.</p>}
      {pending && isAdmin && <form className="review-decision" onSubmit={event => {
        event.preventDefault(); setAttempted(true);
        if (!invalidReason && confirmed && enabled && (canChange || action === 'REJECT')) mutation.mutate();
      }}>
        {!canChange && <p className="notice">Lệnh đã kết thúc hoặc hết hạn. Có thể trả lời yêu cầu; không thể gia hạn hay chuyển tiền từ lệnh cũ.</p>}
        <div className="field"><label htmlFor={ids+'-action'}>Quyết định xử lý</label>
          <select id={ids+'-action'} value={action} disabled={!enabled} onChange={event=>{setAction(event.target.value);setConfirmed(false);mutation.reset();}}>
            {Object.entries(APPEAL_ACTIONS).map(([key,label])=><option key={key} value={key} disabled={!canChange && key!=='REJECT'}>{label}</option>)}
          </select>
        </div>
        <p className="muted review-small">{action==='APPROVE' ? 'Cho phép khách xác nhận bằng PIN trong tối đa 5 phút, không vượt hạn giữ lệnh. Giữ nguyên kết quả AI.' : action==='CANCEL' ? 'Huỷ lệnh này. Tiền chưa bị trừ; khách cần tạo lệnh mới nếu muốn chuyển tiếp.' : 'Trả lời lý do không chấp nhận yêu cầu. Các điều kiện xác minh và hạn giữ lệnh hiện có vẫn áp dụng.'}</p>
        <div className="field"><label htmlFor={ids+'-reason'}>Lý do và phản hồi cho khách</label>
          <textarea id={ids+'-reason'} className="textarea" maxLength={500} value={reason} disabled={!enabled} aria-invalid={attempted&&invalidReason} aria-describedby={ids+'-hint'} onChange={event=>{setReason(event.target.value);setConfirmed(false);}} />
          <span id={ids+'-hint'} className={attempted&&invalidReason?'field__error':'field__hint'}>{attempted&&invalidReason?'Nhập lý do từ 10 đến 500 ký tự.':'Được lưu vào lịch sử và hiển thị cho khách. '+reason.trim().length+'/500'}</span>
        </div>
        <label className="review-confirm"><input type="checkbox" checked={confirmed} disabled={!enabled} onChange={event=>setConfirmed(event.target.checked)} />Tôi đã đọc hồ sơ và xác nhận quyết định này</label>
        {attempted&&!confirmed&&<p className="field__error">Xác nhận quyết định trước khi lưu.</p>}
        <button className={'button '+(action==='CANCEL'?'button--danger':'button--primary')} disabled={!enabled || (!canChange&&action!=='REJECT')}>{mutation.isPending?'Đang lưu…':'Lưu quyết định'}</button>
      </form>}
      {saved && <p role="status" className="notice">Đã lưu quyết định. Khách có thể xem phản hồi trong yêu cầu của mình.</p>}
      {mutation.isError && <p role="alert" className="notice notice--danger">{messageFor(mutation.error)} Nếu chưa rõ kết quả, tải lại trước khi thử lại.</p>}
    </>}
  </div>;
}
