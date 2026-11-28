import { Link, useSearchParams } from 'react-router';
import { reviewApi } from '../api/review';
import { useReviewQuery } from '../review/useReviewQuery';
import { APPEAL_ACTIONS } from '../review/AppealPanel';
import { Forbidden, Loading, ReadError, ReviewActions, ReviewHeading, statusText, when } from '../review/ReviewComponents';

export function AppealsPage() {
  const [params,setParams]=useSearchParams();
  const status=params.get('status')??'PENDING';
  const valid=['PENDING','RESOLVED'].includes(status);
  const query=useReviewQuery(['appeals',status],signal=>reviewApi.appeals(status,signal),valid);
  return <section aria-label="Hộp yêu cầu xem xét">
    <ReviewHeading readOnly={false} title="Yêu cầu xem xét" description="Xem phản hồi của khách về lệnh chuyển bị giữ và quyết định của quản trị viên.">
      <ReviewActions busy={query.isFetching} reload={()=>void query.refetch()} />
    </ReviewHeading>
    {query.denied?<Forbidden/>:<>
      <form className="card filters" onSubmit={event=>event.preventDefault()}><div className="field"><label htmlFor="appeal-status">Tình trạng yêu cầu</label><select id="appeal-status" value={status} onChange={event=>setParams({status:event.target.value})}><option value="PENDING">Chờ xử lý</option><option value="RESOLVED">Đã xử lý</option></select></div><p className="muted review-small">Hiển thị tối đa 50 yêu cầu cũ nhất trong mỗi nhóm. Mở lệnh để xem hồ sơ đầy đủ.</p></form>
      {!valid?<p role="alert" className="notice notice--danger">Tình trạng yêu cầu trên đường dẫn chưa hợp lệ. Chọn lại nhóm cần xem.</p>:<>
        {query.isError&&<ReadError error={query.error} stale={!!query.data} retry={()=>void query.refetch()}/>}
        {query.isPending?<Loading/>:query.data&&<div className="card review-results table-card">
          {!query.data.length?<div className="empty"><h2 className="empty__title">Không có yêu cầu trong nhóm này</h2><p className="muted">Yêu cầu mới sẽ tự xuất hiện khi khách gửi.</p></div>:<table className="table table--cards"><caption className="sr-only">Danh sách yêu cầu xem xét</caption><thead><tr>{['Thời gian gửi','Lý do của khách','Lệnh hiện tại','Kết quả','Hồ sơ'].map(text=><th scope="col" key={text}>{text}</th>)}</tr></thead><tbody>{query.data.map(item=><tr key={item.id}>
            <td data-label="Thời gian gửi">{when(item.requestedAt)}</td><td data-label="Lý do của khách" className="review-complaint">{item.reason}</td>
            <td data-label="Lệnh hiện tại">{statusText(item.currentStatus)}</td><td data-label="Kết quả">{item.action?APPEAL_ACTIONS[item.action]:'Chờ xử lý'}</td>
            <td data-label="Hồ sơ"><Link className="review-detail-link" to={'/transfers/'+item.transferId}>Xem hồ sơ</Link></td>
          </tr>)}</tbody></table>}
        </div>}
      </>}
    </>}
  </section>;
}
