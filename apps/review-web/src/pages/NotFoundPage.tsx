import { Link } from 'react-router';

export function NotFoundPage() {
  return (
    <main className="notfound">
      <div className="card notfound__card">
        <p className="notfound__code">404</p>
        <h1 className="title">Không tìm thấy trang</h1>
        <p className="muted">Đường dẫn này không tồn tại hoặc đã bị đổi.</p>
        <Link to="/transfers" className="button button--primary">
          Về trang Lệnh chuyển
        </Link>
      </div>
    </main>
  );
}
