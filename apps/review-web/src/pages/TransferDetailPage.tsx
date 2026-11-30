import { useParams, useSearchParams } from 'react-router';
import { ApiError } from '../api/client';
import { filterSearch, filtersFrom, reviewApi } from '../api/review';
import { Forbidden, Loading, ReadError, ReadMetadata, ReviewActions, ReviewHeading, RiskBadge, StatusBadge, money, person, reasonText, recommendationText, when } from '../review/ReviewComponents';
import { useReviewQuery } from '../review/useReviewQuery';
import { ManualReviewPanel } from '../review/ManualReviewPanel';
import { useSession } from '../session/session';

export function TransferDetailPage() {
  const { id = '' } = useParams();
  const session = useSession();
  const [params] = useSearchParams();
  const search = filterSearch(filtersFrom(params), params.get('cursor')).toString();
  const query = useReviewQuery(['detail', id], signal => reviewApi.detail(id, signal));
  const data = query.data;
  return <section aria-label="Chi tiết lệnh chuyển">
    <ReviewHeading readOnly={false} title="Chi tiết lệnh chuyển" description="Đọc trạng thái và cuộc xác minh đã lưu của giao dịch." back={(params.get('fromQueue')==='held'?'/held':'/transfers') + (search ? '?' + search : '')}>
      <ReviewActions busy={query.isFetching} reload={() => void query.refetch()} />
    </ReviewHeading>
    {query.denied ? <Forbidden /> : <>
      {query.isError && (query.error instanceof ApiError && query.error.status === 404
        ? <div className="card empty"><h2>Chưa tìm thấy lệnh trong dữ liệu review</h2><p className="muted">Kiểm tra đường dẫn hoặc quay lại danh sách. Lệnh mới có thể chưa được cập nhật vào dữ liệu review.</p></div>
        : <ReadError error={query.error} stale={!!data} retry={() => void query.refetch()} />)}
      {query.isPending ? <Loading /> : data && <>
        {data.sourceAhead && <div className="notice review-lag" role="status"><strong>Trạng thái gốc đã thay đổi</strong><p>Dữ liệu review chưa phản ánh đầy đủ thay đổi này. Trạng thái hiện tại bên dưới được đọc từ lệnh gốc.</p></div>}
        <div className="review-detail-grid">
          <div className="card review-panel">
            <div className="review-panel-head"><h2>Thông tin giao dịch</h2><RiskBadge value={data.projected.riskLevel} /></div>
            <p className="review-total">{money(data.projected.amountMinor)}</p>
            <dl className="review-facts">
              <div><dt>Người chuyển</dt><dd>{person(data.projected.sender)}</dd></div>
              <div><dt>Người nhận</dt><dd>{person(data.projected.recipient)}</dd></div>
              <div><dt>Thời gian tạo</dt><dd>{when(data.projected.createdAt)}</dd></div>
              <div><dt>Trạng thái trong review</dt><dd><StatusBadge value={data.projected.status} /></dd></div>
              <div><dt>Trạng thái hiện tại</dt><dd><StatusBadge value={data.current.status} /></dd></div>
              <div><dt>Lý do xác minh</dt><dd>{reasonText(data.current.holdReason)}</dd></div>
              <div><dt>Hạn giữ lệnh</dt><dd>{when(data.current.expiresAt)}</dd></div>
              <div><dt>Hoàn tất chuyển tiền</dt><dd>{when(data.current.releasedAt)}</dd></div>
            </dl>
            <div className="review-note"><h3>Nội dung chuyển khoản</h3><p>{data.current.note || 'Không có nội dung chuyển khoản.'}</p></div>
            <dl className="review-facts review-identifiers"><div><dt>Mã lệnh</dt><dd>{data.current.id}</dd></div><div><dt>Phiên bản</dt><dd>Review {data.projected.version}, hiện tại {data.current.version}</dd></div></dl>
          </div>
          <div className="card review-panel">
            <div className="review-panel-head"><h2>Cuộc xác minh</h2><span className="pill">{data.intervention ? (data.intervention.status === 'CLOSED' ? 'Đã kết thúc' : 'Đang xác minh') : 'Không có'}</span></div>
            {data.intervention ? <>
              <dl className="review-facts">
                <div><dt>Hình thức</dt><dd>{data.intervention.mode === 'AI' ? 'Trợ lý AI' : 'Câu hỏi dự phòng'}</dd></div>
                <div><dt>Khuyến nghị đã lưu</dt><dd>{recommendationText(data.intervention.recommendation)}</dd></div>
                <div><dt>Thời gian kết thúc</dt><dd>{when(data.intervention.closedAt)}</dd></div>
              </dl>
              <p className="muted review-small">Khuyến nghị là kết quả xác minh đã lưu, không phải kết luận chắc chắn về gian lận.</p>
              {data.transcript.length ? <ol className="review-transcript" aria-label="Nội dung xác minh">{data.transcript.map(turn => <li key={turn.seq}>
                <div className="review-turn-label">Câu {turn.seq} <span>{turn.questionSource === 'AI' ? 'Trợ lý AI' : 'Câu hỏi dự phòng'}</span></div>
                <p className="review-question">{turn.question}</p>
                <div className="review-answer"><span>Người dùng</span><p>{turn.answer ?? 'Chưa có câu trả lời hoàn tất.'}</p>{turn.answeredAt && <time dateTime={turn.answeredAt}>{when(turn.answeredAt)}</time>}</div>
              </li>)}</ol> : <p className="review-note">Chưa có câu hỏi đã lưu.</p>}
            </> : <div className="empty review-no-dialogue"><h3>Không có cuộc xác minh</h3><p className="muted">Giao dịch này không có cuộc xác minh được lưu.</p></div>}
          </div>
        </div>
        <ReadMetadata data={data} />
        <ManualReviewPanel key={id+':'+session.user?.id+':'+session.user?.role} data={data} onRefresh={()=>void query.refetch()} />
      </>}
    </>}
  </section>;
}
