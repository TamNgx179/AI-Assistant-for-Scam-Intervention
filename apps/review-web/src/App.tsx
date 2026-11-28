import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Navigate, RouterProvider, createBrowserRouter, createMemoryRouter, type RouteObject } from 'react-router';

import { AppShell } from './pages/AppShell';
import { FeatureFlagsPage } from './pages/FeatureFlagsPage';
import { LoginPage } from './pages/LoginPage';
import { NotFoundPage } from './pages/NotFoundPage';
import { TransfersPage } from './pages/TransfersPage';
import { TransferDetailPage } from './pages/TransferDetailPage';
import { StatsPage } from './pages/StatsPage';
import { bootstrap, getSession, subscribeSession, useSession } from './session/session';

export const routes: RouteObject[] = [
  { path: '/login', element: <LoginPage /> },
  {
    path: '/',
    element: <AppShell />,
    children: [
      { index: true, element: <Navigate to="/transfers" replace /> },
      { path: 'transfers', element: <TransfersPage /> },
      { path: 'transfers/:id', element: <TransferDetailPage /> },
      { path: 'stats', element: <StatsPage /> },
      { path: 'held', element: <TransfersPage heldOnly /> },
      { path: 'appeals', element: <Navigate to="/held" replace /> },
      { path: 'flags', element: <FeatureFlagsPage /> },
    ],
  },
  { path: '*', element: <NotFoundPage /> },
];

function Splash() {
  return (
    <div className="splash" role="status" aria-live="polite">
      <span className="spinner" aria-hidden="true" />
      <span>Đang kiểm tra phiên đăng nhập…</span>
    </div>
  );
}

/** `initialPath` switches to an in-memory router (tests). */
export function App({ initialPath, client }: { initialPath?: string; client?: QueryClient }) {
  const session = useSession();
  const [queryClient] = useState(() => client ?? new QueryClient({ defaultOptions: { queries: { retry: 1 }, mutations: { retry: false } } }));
  const [router] = useState(() =>
    initialPath ? createMemoryRouter(routes, { initialEntries: [initialPath] }) : createBrowserRouter(routes, { basename: import.meta.env.BASE_URL }),
  );

  useEffect(() => {
    const identity = () => {
      const value = getSession();
      return value.status + ':' + (value.user?.id ?? '') + ':' + (value.user?.role ?? '');
    };
    let previous = identity();
    return subscribeSession(() => {
      const next = identity();
      if (previous !== next) {
        previous = next;
        void queryClient.cancelQueries();
        queryClient.clear();
      }
    });
  }, [queryClient]);

  useEffect(() => {
    if (session.status === 'loading') void bootstrap();
    // Run once on start: later changes come from sign-in / sign-out.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return (
    <QueryClientProvider client={queryClient}>{session.status === 'loading' ? <Splash /> : <RouterProvider router={router} />}</QueryClientProvider>
  );
}
