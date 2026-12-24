import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Bell, CheckCheck, Loader2 } from 'lucide-react';
import api from '../../api/axios';
import { useSprint } from '../../context/SprintContext';

interface NotificationItem {
  id: number;
  type: string;
  projectId: number | null;
  taskId: number | null;
  title: string;
  message: string;
  read: boolean;
  createdAt: string;
}

interface NotificationList {
  notifications: NotificationItem[];
  unreadCount: number;
}

const POLL_INTERVAL_MS = 20000;

const formatRelativeTime = (value: string) => {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return '';
  const seconds = Math.max(0, Math.floor((Date.now() - date.getTime()) / 1000));
  if (seconds < 60) return 'just now';
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes}m ago`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours}h ago`;
  const days = Math.floor(hours / 24);
  if (days < 7) return `${days}d ago`;
  return date.toLocaleDateString('en-US', { month: 'short', day: 'numeric' });
};

const NotificationBell: React.FC = () => {
  const { projects, setCurrentProject } = useSprint();
  const [open, setOpen] = useState(false);
  const [notifications, setNotifications] = useState<NotificationItem[]>([]);
  const [unreadCount, setUnreadCount] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const panelRef = useRef<HTMLDivElement>(null);

  const load = useCallback(async (silent: boolean) => {
    if (!silent) setLoading(true);
    try {
      const res = await api.get<NotificationList>('/notifications');
      setNotifications(res.data.notifications || []);
      setUnreadCount(res.data.unreadCount || 0);
      setError('');
    } catch {
      // A failed poll keeps the last list on screen. Only an explicit open shows the error.
      if (!silent) setError('Could not load notifications.');
    } finally {
      if (!silent) setLoading(false);
    }
  }, []);

  useEffect(() => {
    load(true);
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible') load(true);
    }, POLL_INTERVAL_MS);
    const onFocus = () => load(true);
    window.addEventListener('focus', onFocus);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener('focus', onFocus);
    };
  }, [load]);

  useEffect(() => {
    if (!open) return;
    const onClick = (event: MouseEvent) => {
      if (panelRef.current && !panelRef.current.contains(event.target as Node)) {
        setOpen(false);
      }
    };
    document.addEventListener('mousedown', onClick);
    return () => document.removeEventListener('mousedown', onClick);
  }, [open]);

  const toggleOpen = () => {
    if (!open) load(false);
    setOpen(prev => !prev);
  };

  const handleNotificationClick = async (item: NotificationItem) => {
    if (!item.read) {
      try {
        await api.patch(`/notifications/${item.id}/read`);
        setNotifications(prev => prev.map(entry => (entry.id === item.id ? { ...entry, read: true } : entry)));
        setUnreadCount(prev => Math.max(0, prev - 1));
      } catch {
        // The item stays unread; the next poll shows the real state.
      }
    }
    setOpen(false);
    if (item.projectId) {
      const project = projects.find(candidate => candidate.id === item.projectId);
      if (project) setCurrentProject(project);
    }
  };

  const markAllRead = async () => {
    try {
      await api.post('/notifications/read-all');
      setNotifications(prev => prev.map(entry => ({ ...entry, read: true })));
      setUnreadCount(0);
      setError('');
    } catch {
      setError('Could not mark notifications as read.');
    }
  };

  return (
    <div className="relative" ref={panelRef}>
      <button
        type="button"
        onClick={toggleOpen}
        aria-haspopup="menu"
        aria-expanded={open}
        aria-label={unreadCount > 0 ? `Notifications, ${unreadCount} unread` : 'Notifications'}
        className="relative flex h-9 w-9 items-center justify-center rounded-lg border border-line bg-surface text-ink-soft transition hover:border-line-strong hover:text-ink"
      >
        <Bell size={16} />
        {unreadCount > 0 && (
          <span className="absolute -right-1 -top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-danger px-1 text-[9px] font-bold leading-none text-white tnum">
            {unreadCount > 99 ? '99+' : unreadCount}
          </span>
        )}
      </button>

      {open && (
        <div className="absolute right-0 top-full z-50 mt-2 w-80 overflow-hidden rounded-xl border border-line bg-surface shadow-2xl">
          <div className="flex items-center justify-between gap-2 border-b border-line bg-surface-2 px-4 py-2.5">
            <div className="flex items-center gap-1.5">
              <span className="text-xs font-bold text-ink">Notifications</span>
              {unreadCount > 0 && (
                <span className="chip border-brand/25 bg-brand-soft text-brand tnum">{unreadCount}</span>
              )}
            </div>
            <button
              type="button"
              onClick={markAllRead}
              disabled={unreadCount === 0}
              className="inline-flex items-center gap-1 text-[10px] font-semibold text-brand transition hover:underline disabled:cursor-default disabled:text-ink-faint disabled:no-underline"
            >
              <CheckCheck size={12} />
              Mark all as read
            </button>
          </div>

          <div className="max-h-96 overflow-y-auto">
            {loading && notifications.length === 0 && (
              <div className="flex items-center justify-center gap-2 py-8 text-[11px] text-ink-faint">
                <Loader2 size={13} className="animate-spin" />
                Loading…
              </div>
            )}
            {!loading && error && notifications.length === 0 && (
              <p className="px-4 py-6 text-center text-[11px] text-danger">{error}</p>
            )}
            {!loading && !error && notifications.length === 0 && (
              <p className="px-4 py-8 text-center text-[11px] text-ink-faint">No notifications yet.</p>
            )}
            {notifications.map(item => (
              <button
                key={item.id}
                type="button"
                onClick={() => handleNotificationClick(item)}
                className={`flex w-full items-start gap-2.5 border-b border-line px-4 py-2.5 text-left transition last:border-b-0 hover:bg-brand-soft ${
                  item.read ? 'bg-surface' : 'bg-brand-soft/50'
                }`}
              >
                <span className={`mt-1.5 h-1.5 w-1.5 shrink-0 rounded-full ${item.read ? 'bg-line-strong' : 'bg-brand'}`} />
                <span className="min-w-0 flex-1">
                  <span className="flex items-baseline justify-between gap-2">
                    <span className={`truncate text-[11px] ${item.read ? 'font-medium text-ink-soft' : 'font-bold text-ink'}`}>
                      {item.title}
                    </span>
                    <span className="shrink-0 text-[9px] text-ink-faint">{formatRelativeTime(item.createdAt)}</span>
                  </span>
                  <span className="mt-0.5 block text-[10px] leading-relaxed text-ink-soft">{item.message}</span>
                </span>
              </button>
            ))}
          </div>
        </div>
      )}
    </div>
  );
};

export default NotificationBell;
