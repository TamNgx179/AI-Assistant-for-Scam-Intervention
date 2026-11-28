import { BarChart3, ListChecks, LogOut, Menu, ToggleLeft, X, MessageSquare } from 'lucide-react';
import { useEffect, useState } from 'react';
import { NavLink, Navigate, Outlet, useLocation } from 'react-router';

import icon from '../components/shark-hero.png';
import { signOut, useSession } from '../session/session';

const ROLE_LABEL = { ADMIN: 'Quản trị viên', REVIEWER: 'Kiểm duyệt', USER: 'Người dùng' } as const;

/** Signed-in layout: top bar, side navigation (a drawer below 1024 px) and the page. */
export function AppShell() {
  const session = useSession();
  const location = useLocation();
  const [menuOpen, setMenuOpen] = useState(false);
  const [leaving, setLeaving] = useState(false);

  useEffect(() => setMenuOpen(false), [location.pathname]);

  if (session.status !== 'signedIn' || !session.user) return <Navigate to="/login" replace />;

  return (
    <div className="shell">
      <header className="topbar">
        <button
          type="button"
          className="icon-button topbar__menu"
          aria-label={menuOpen ? 'Đóng menu' : 'Mở menu'}
          aria-expanded={menuOpen}
          aria-controls="side-nav"
          onClick={() => setMenuOpen((value) => !value)}
        >
          {menuOpen ? <X size={22} /> : <Menu size={22} />}
        </button>
        <div className="topbar__brand">
          <img src={icon} alt="" className="topbar__logo" />
          <span>Secure Shark</span>
        </div>
        <div className="topbar__user">
          <span className="topbar__email" title={session.user.email}>
            {session.user.email}
          </span>
          <span className="pill topbar__role">{ROLE_LABEL[session.user.role]}</span>
          <button
            type="button"
            className="button button--ghost"
            aria-label="Đăng xuất"
            disabled={leaving}
            onClick={() => {
              setLeaving(true);
              void signOut();
            }}
          >
            <LogOut size={18} aria-hidden="true" />
            <span className="button__label">Đăng xuất</span>
          </button>
        </div>
      </header>
      <nav id="side-nav" className={`sidenav${menuOpen ? ' sidenav--open' : ''}`} aria-label="Điều hướng chính">
        <NavLink to="/transfers" className={({ isActive }) => `sidenav__item${isActive ? ' sidenav__item--active' : ''}`}>
          <ListChecks size={20} aria-hidden="true" />
          <span>Lệnh chuyển</span>
        </NavLink>
        <NavLink to="/flags" className={({ isActive }) => `sidenav__item${isActive ? ' sidenav__item--active' : ''}`}>
          <ToggleLeft size={20} aria-hidden="true" />
          <span>Feature flags</span>
        </NavLink>
        <NavLink to="/stats" className={({ isActive }) => `sidenav__item${isActive ? ' sidenav__item--active' : ''}`}>
          <BarChart3 size={20} aria-hidden="true" />
          <span>Thống kê</span>
        </NavLink>
        <NavLink to="/appeals" className={({isActive})=>`sidenav__item${isActive?' sidenav__item--active':''}`}>
          <MessageSquare size={20} aria-hidden="true" />
          <span>Yêu cầu xem xét</span>
        </NavLink>
      </nav>
      {menuOpen ? <div className="scrim" aria-hidden="true" onClick={() => setMenuOpen(false)} /> : null}
      <main className="content">
        <Outlet />
      </main>
    </div>
  );
}
