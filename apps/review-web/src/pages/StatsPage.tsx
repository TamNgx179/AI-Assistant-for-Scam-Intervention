import { Link, useSearchParams } from 'react-router';
import { ArrowRight, BarChart3 } from 'lucide-react';
import { RISKS, STATUSES, filterErrors, filterSearch, filtersFrom, reviewApi } from '../api/review';
import { Filters, Forbidden, Loading, ReadError, ReadMetadata, ReviewActions, ReviewHeading, RiskBadge } from '../review/ReviewComponents';
import { useReviewQuery } from '../review/useReviewQuery';

export function StatsPage() {
  const [params, setParams] = useSearchParams();
  const filters = filtersFrom(params);
  const valid = Object.keys(filterErrors(filters)).length === 0;
  const query = useReviewQuery(['stats', filters], signal => reviewApi.stats(filters, signal), valid);
  const data = query.data;
  const search = filterSearch(filters).toString();
  return <section aria-label="Thống kê lệnh chuyển">
    <ReviewHeading title="Thống kê" description="Số lượng lệnh đã có kết quả trong dữ liệu review, theo cùng một bộ lọc.">
      <ReviewActions busy={query.isFetching} reload={() => void query.refetch()} />
    </ReviewHeading>
    {query.denied ? <Forbidden /> : <>
      <Filters applied={filters} onApply={next => setParams(filterSearch(next))} />
      {!valid ? <p className="notice notice--danger" role="alert">Bộ lọc trên đường dẫn chưa hợp lệ. Điều chỉnh rồi chọn Áp dụng.</p> : <>
        {query.isError && <ReadError error={query.error} stale={!!data} retry={() => void query.refetch()} />}
        {query.isPending ? <Loading /> : data && <>
          <div className="review-stats" aria-label="Số lượng theo trạng thái">
            <div className="card review-stat review-stat--total"><BarChart3 size={22} aria-hidden="true" /><span>Tổng lệnh</span><strong>{data.total.toLocaleString('vi-VN')}</strong></div>
            {Object.entries(STATUSES).map(([key, label]) => <div key={key} className="card review-stat"><span>{label}</span><strong>{(data.byStatus[key] ?? 0).toLocaleString('vi-VN')}</strong></div>)}
          </div>
          <div className="card review-panel review-risk-panel"><div className="review-panel-head"><h2>Phân bố rủi ro</h2><Link className="review-text-link" to={'/transfers' + (search ? '?' + search : '')}>Xem các lệnh<ArrowRight size={16} aria-hidden="true" /></Link></div>
            <p className="muted">Mức rủi ro được lưu trên từng lệnh. Chưa xác định có nghĩa là chưa có mức rủi ro, không đồng nghĩa với an toàn.</p>
            <table className="table review-risk-table"><caption className="sr-only">Số lệnh theo mức rủi ro</caption><thead><tr><th scope="col">Mức rủi ro</th><th scope="col">Số lệnh</th></tr></thead><tbody>{Object.keys(RISKS).map(key => <tr key={key}><th scope="row"><RiskBadge value={key} /></th><td>{(data.byRisk[key] ?? 0).toLocaleString('vi-VN')}</td></tr>)}</tbody></table>
            {data.total === 0 && <p className="review-note">Chưa có lệnh khớp bộ lọc này. Thử khoảng ngày khác hoặc xoá bộ lọc.</p>}
          </div>
          <ReadMetadata data={data} />
        </>}
      </>}
    </>}
  </section>;
}
