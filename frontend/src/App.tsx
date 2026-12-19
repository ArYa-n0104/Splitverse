import { Navigate, Route, Routes, useLocation } from 'react-router';
import { useEffect } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useMe } from './lib/hooks';
import { flush, openOutbox } from './lib/outbox';
import { usePrefs } from './lib/prefs';
import { t } from './lib/i18n';
import Shell from './components/Shell';
import Landing from './pages/Landing';
import { ForgotPassword, Login, Register, ResetPassword, VerifyEmail } from './pages/Auth';
import DashboardPage from './pages/Dashboard';
import GroupsPage from './pages/Groups';
import GroupPage from './pages/Group';
import FriendsPage from './pages/Friends';
import FriendPage from './pages/Friend';
import ExpensePage from './pages/Expense';
import ActivityPage from './pages/Activity';
import SearchPage from './pages/Search';
import SettingsPage from './pages/Settings';
import InsightsPage from './pages/Insights';
import AdminPage from './pages/Admin';
import { JoinPage, PENDING_JOIN } from './components/Invite';

export default function App() {
  const me = useMe();
  const loc = useLocation();
  const qc = useQueryClient();
  const { lang } = usePrefs();
  const userId = me.data?.id ?? null;
  useEffect(() => {
    openOutbox(userId);
    if (userId) flush().then((n) => { if (n) qc.invalidateQueries(); });
  }, [userId, qc]);
  // Someone opened a join link before signing in: once they're in, take them back to it.
  const signedOut = !me.isLoading && !me.data;
  if (signedOut && loc.pathname.startsWith('/join/')) localStorage.setItem(PENDING_JOIN, loc.pathname);
  const pendingJoin = userId ? localStorage.getItem(PENDING_JOIN) : null;
  if (me.isLoading) return <div className="empty">{t('Loading…')}</div>;
  const user = me.data ?? null;

  const publicOnly = (el: React.ReactElement) => (user ? <Navigate to="/dashboard" replace /> : el);

  return (
    <Routes key={lang}>
      <Route path="/" element={user ? <Navigate to="/dashboard" replace /> : <Landing />} />
      <Route path="/login" element={publicOnly(<Login />)} />
      <Route path="/register" element={publicOnly(<Register />)} />
      <Route path="/forgot-password" element={<ForgotPassword />} />
      <Route path="/reset-password" element={<ResetPassword />} />
      <Route path="/verify-email" element={<VerifyEmail />} />
      {user ? (
        <Route element={<Shell me={user} />}>
          <Route path="/dashboard" element={pendingJoin && /^\/join\/[\w-]+$/.test(pendingJoin) ? <Navigate to={pendingJoin} replace /> : <DashboardPage me={user} />} />
          <Route path="/join/:token" element={<JoinPage />} />
          <Route path="/groups" element={<GroupsPage />} />
          <Route path="/groups/:id" element={<GroupPage me={user} />} />
          <Route path="/friends" element={<FriendsPage />} />
          <Route path="/friends/:id" element={<FriendPage me={user} />} />
          <Route path="/expenses/:id" element={<ExpensePage me={user} />} />
          <Route path="/activity" element={<ActivityPage />} />
          <Route path="/search" element={<SearchPage me={user} />} />
          <Route path="/insights" element={<InsightsPage me={user} />} />
          <Route path="/settings" element={<SettingsPage me={user} />} />
          <Route path="/admin" element={<AdminPage />} />
          <Route path="*" element={<div className="empty"><h2>{t('Nothing here')}</h2><p>{t("That page doesn't exist, or you don't have access to it.")}</p></div>} />
        </Route>
      ) : (
        <Route path="*" element={<Navigate to={`/login?next=${encodeURIComponent(loc.pathname + loc.search)}`} replace />} />
      )}
    </Routes>
  );
}
