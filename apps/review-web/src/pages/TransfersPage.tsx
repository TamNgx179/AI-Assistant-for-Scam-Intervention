import { Link, useSearchParams } from 'react-router';
import { ArrowRight, ListFilter } from 'lucide-react';
import { filterErrors, filterSearch, filtersFrom, reviewApi } from '../api/review';
import { Empty, Filters, Forbidden, Loading, ReadError, ReadMetadata, ReviewActions, ReviewHeading, RiskBadge, StatusBadge, money, person, when } from '../review/ReviewComponents';
import { useReviewQuery } from '../review/useReviewQuery';

export function TransfersPage({ heldOnly = false }: { heldOnly?: boolean }) {
  const [params, setParams] = useSearchParams();
  const filters = { ...filtersFrom(params), ...(heldOnly ? {status:'HELD'} : {}) };
  const cursor = params.get('cursor');
  const valid = Object.keys(filterErrors(filters)).length === 0;
  const query = useReviewQuery(['transfers', filters, cursor], signal => reviewApi.list(filters, cursor, signal), valid, !cursor);
  const detailParams=filterSearch(filters,cursor);
  if(heldOnly) detailParams.set('fromQueue','held');
  const search = detailParams.toString();
  const back = search ? '?' + search : '';
  const first = () => setParams(filterSearch(filters));
  return <section aria-label="Danh sách lệnh chuyển">
    <ReviewHeading readOnly={!heldOnly} title={heldOnly ? "Lệnh đang giữ" : "Lệnh chuyển"} description={heldOnly ? "Chủ động kiểm tra lệnh cần xác minh. Mở hồ sơ để đọc trạng thái hiện tại và xử lý." : "Theo dõi kết quả giao dịch và các lệnh cần xác minh."}>
      <ReviewActions busy={query.isFetching} pollingAvailable={!cursor} reload={() => { if (cursor) first(); else void query.refetch(); }} />
    </ReviewHeading>
    {query.denied ? <Forbidden /> : <>
      <Filters lockedStatus={heldOnly} applied={filters} onApply={next => setParams(filterSearch(next))} />
      {!valid ? <p className="notice notice--danger" role="alert">Bộ lọc trên đường dẫn chưa hợp lệ. Điều chỉnh rồi chọn Áp dụng.</p> : <>
        {query.isError && <ReadError error={query.error} stale={!!query.data} retry={() => void query.refetch()} reset={first} />}
        <div className="card table-card review-results">
          <div className="review-results-head"><div className="review-results-label"><ListFilter size={19} aria-hidden="true" /><h2>{heldOnly ? "Hàng chờ kiểm tra" : "Danh sách giao dịch"}</h2></div>
            <span role="status" aria-live="polite" aria-atomic="true">{query.data ? query.data.total.toLocaleString('vi-VN') + ' lệnh khớp bộ lọc' : 'Đang đọc danh sách'}</span>
            <Link to={'/stats' + (filterSearch(filters).size ? '?' + filterSearch(filters) : '')} className="review-text-link">Xem thống kê<ArrowRight size={15} aria-hidden="true" /></Link>
          </div>
          {query.isPending ? <Loading /> : query.data ? <>
            {query.data.items.length === 0 ? <Empty filtered={Object.values(filters).some(Boolean)} /> : <table className="table table--cards review-table"><caption className="sr-only">Danh sách lệnh chuyển, mới nhất trước</caption><thead><tr>{['Thời gian', 'Người chuyển', 'Người nhận', 'Số tiền', 'Rủi ro', 'Trạng thái', 'Chi tiết'].map(label => <th key={label} scope="col">{label}</th>)}</tr></thead><tbody>
              {query.data.items.map(item => <tr key={item.id}>
                <td data-label="Thời gian"><time dateTime={item.createdAt}>{when(item.createdAt)}</time></td>
                <td data-label="Người chuyển">{person(item.sender)}</td><td data-label="Người nhận">{person(item.recipient)}</td>
                <td data-label="Số tiền" className="review-amount">{money(item.amountMinor)}</td>
                <td data-label="Rủi ro"><RiskBadge value={item.riskLevel} /></td><td data-label="Trạng thái"><StatusBadge value={item.status} /></td>
                <td data-label="Chi tiết"><Link className="review-detail-link" to={'/transfers/' + item.id + back} aria-label={'Xem lệnh ' + item.id}>Xem lệnh<ArrowRight size={15} aria-hidden="true" /></Link></td>
              </tr>)}
            </tbody></table>}
            <div className="review-results-footer"><ReadMetadata data={query.data} /><div className="review-pagination">{cursor && <button className="button button--ghost" onClick={first}>Về trang đầu</button>}{query.data.nextCursor && <button className="button button--ghost" disabled={query.isFetching} onClick={() => setParams(filterSearch(filters, query.data!.nextCursor))}>Trang tiếp<ArrowRight size={16} aria-hidden="true" /></button>}</div></div>
          </> : null}
        </div>
      </>}
    </>}
  </section>;
}
