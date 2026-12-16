import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import api from '../api/axios';
import { useAuth } from '../context/AuthContext';
import type { Role } from '../context/AuthContext';
import { useTheme } from '../context/ThemeContext';
import {
  AlertTriangle,
  Check,
  CheckCircle2,
  Eye,
  EyeOff,
  Loader2,
  LockKeyhole,
  Mail,
  Moon,
  Palette,
  ShieldCheck,
  Sun,
  UserRound,
} from 'lucide-react';

type SectionKey = 'profile' | 'security' | 'appearance';

interface ProfileData {
  id: number;
  email: string;
  fullName: string;
  role: Role;
  capacityPoints: number;
  createdAt?: string;
}

interface Feedback {
  type: 'success' | 'error';
  text: string;
}

interface SectionDefinition {
  key: SectionKey;
  label: string;
  hint: string;
  icon: React.ComponentType<{ size?: number; className?: string }>;
}

const SECTIONS: SectionDefinition[] = [
  { key: 'profile', label: 'Profile', hint: 'Name and capacity', icon: UserRound },
  { key: 'security', label: 'Security', hint: 'Password', icon: LockKeyhole },
  { key: 'appearance', label: 'Appearance', hint: 'Theme', icon: Palette },
];

/* The preview must show both palettes at once, so it uses fixed display colours. */
const THEME_PREVIEWS = {
  light: { page: '#faf7f1', surface: '#ffffff', line: '#e8dfd1', ink: '#211e19', soft: '#d8cab6', brand: '#e2560e', leaf: '#4f7c12' },
  dark: { page: '#13110d', surface: '#221d17', line: '#3b342a', ink: '#f4eee3', soft: '#514738', brand: '#fb8b3c', leaf: '#b3e04b' },
} as const;

const FeedbackBanner: React.FC<{ feedback: Feedback | null }> = ({ feedback }) => {
  if (!feedback) return null;
  const isSuccess = feedback.type === 'success';
  return (
    <div
      role={isSuccess ? 'status' : 'alert'}
      className={`flex items-start gap-2 rounded-lg border px-3 py-2 text-xs ${
        isSuccess ? 'border-leaf/25 bg-leaf-soft text-leaf' : 'border-danger/30 bg-danger-soft text-danger'
      }`}
    >
      {isSuccess ? (
        <CheckCircle2 size={14} className="mt-0.5 shrink-0" />
      ) : (
        <AlertTriangle size={14} className="mt-0.5 shrink-0" />
      )}
      <span>{feedback.text}</span>
    </div>
  );
};

const PasswordField: React.FC<{
  id: string;
  label: string;
  value: string;
  onChange: (value: string) => void;
  autoComplete: string;
  placeholder?: string;
  helper?: string;
}> = ({ id, label, value, onChange, autoComplete, placeholder, helper }) => {
  const [visible, setVisible] = useState(false);
  return (
    <div className="space-y-1.5">
      <label htmlFor={id} className="label-xs">
        {label}
      </label>
      <div className="relative">
        <input
          id={id}
          type={visible ? 'text' : 'password'}
          value={value}
          onChange={event => onChange(event.target.value)}
          autoComplete={autoComplete}
          placeholder={placeholder}
          className="input pr-10"
        />
        <button
          type="button"
          onClick={() => setVisible(open => !open)}
          aria-label={visible ? `Hide ${label.toLowerCase()}` : `Show ${label.toLowerCase()}`}
          aria-pressed={visible}
          className="absolute right-2 top-1/2 -translate-y-1/2 rounded-md p-1 text-ink-faint transition hover:text-ink"
        >
          {visible ? <EyeOff size={14} /> : <Eye size={14} />}
        </button>
      </div>
      {helper && <p className="text-[10px] text-ink-faint">{helper}</p>}
    </div>
  );
};

const ThemePreview: React.FC<{ mode: 'light' | 'dark' }> = ({ mode }) => {
  const colors = THEME_PREVIEWS[mode];
  return (
    <div
      aria-hidden="true"
      className="overflow-hidden rounded-xl border"
      style={{ backgroundColor: colors.page, borderColor: colors.line }}
    >
      <div
        className="flex items-center gap-1.5 border-b px-2.5 py-2"
        style={{ borderColor: colors.line, backgroundColor: colors.surface }}
      >
        <span className="flex h-4 w-4 items-center justify-center rounded text-[8px] font-black text-white" style={{ backgroundColor: colors.brand }}>
          B
        </span>
        <span className="h-1.5 w-10 rounded-full" style={{ backgroundColor: colors.soft }} />
        <span className="ml-auto h-3 w-3 rounded-full" style={{ backgroundColor: colors.line }} />
      </div>
      <div className="grid grid-cols-3 gap-1.5 p-2.5">
        {[0, 1, 2].map(column => (
          <div
            key={column}
            className="space-y-1.5 rounded-lg border p-1.5"
            style={{ borderColor: colors.line, backgroundColor: colors.surface }}
          >
            <span className="block h-1 w-6 rounded-full" style={{ backgroundColor: colors.soft }} />
            <span
              className="block h-5 rounded border-l-2"
              style={{ backgroundColor: `${colors.ink}0f`, borderColor: column === 0 ? colors.brand : colors.line }}
            />
            <span className="block h-5 rounded" style={{ backgroundColor: `${colors.ink}0a` }} />
          </div>
        ))}
      </div>
      <div className="flex items-center gap-1.5 px-2.5 pb-2.5">
        <span className="h-1.5 w-12 rounded-full" style={{ backgroundColor: colors.soft }} />
        <span className="ml-auto h-3.5 w-9 rounded" style={{ backgroundColor: colors.leaf }} />
      </div>
    </div>
  );
};

const Settings: React.FC = () => {
  const { user, updateUser } = useAuth();
  const { theme, setTheme } = useTheme();
  const [searchParams, setSearchParams] = useSearchParams();

  const rawTab = searchParams.get('tab');
  const activeSection: SectionKey = SECTIONS.some(section => section.key === rawTab)
    ? (rawTab as SectionKey)
    : 'profile';

  /* ---------------- Profile ---------------- */

  const [profile, setProfile] = useState<ProfileData | null>(user);
  const [loadingProfile, setLoadingProfile] = useState(true);
  const [profileLoadError, setProfileLoadError] = useState('');
  const [fullName, setFullName] = useState(user?.fullName ?? '');
  const [capacity, setCapacity] = useState(String(user?.capacityPoints ?? 40));
  const [savingProfile, setSavingProfile] = useState(false);
  const [profileFeedback, setProfileFeedback] = useState<Feedback | null>(null);
  const formEditedRef = useRef(false);

  const applyProfile = useCallback(
    (next: ProfileData) => {
      setProfile(next);
      updateUser(next);
      if (!formEditedRef.current) {
        setFullName(next.fullName);
        setCapacity(String(next.capacityPoints));
      }
    },
    [updateUser],
  );

  const loadProfile = useCallback(async () => {
    setLoadingProfile(true);
    setProfileLoadError('');
    try {
      const response = await api.get<ProfileData>('/users/me');
      applyProfile(response.data);
    } catch (err: any) {
      setProfileLoadError(
        err.response?.data?.error || err.response?.data?.message || 'Could not refresh your profile.',
      );
    } finally {
      setLoadingProfile(false);
    }
  }, [applyProfile]);

  useEffect(() => {
    void loadProfile();
  }, [loadProfile]);

  const normalizedName = fullName.trim().replace(/\s+/g, ' ');
  const capacityNumber = Number(capacity);
  const nameValid = normalizedName.length >= 2 && normalizedName.length <= 80;
  const capacityValid = Number.isInteger(capacityNumber) && capacityNumber >= 1 && capacityNumber <= 200;
  const profileDirty =
    !!profile && (normalizedName !== profile.fullName || capacityNumber !== profile.capacityPoints);

  const handleSaveProfile = async (event: React.FormEvent) => {
    event.preventDefault();
    setProfileFeedback(null);
    if (!nameValid) {
      setProfileFeedback({ type: 'error', text: 'Enter your full name (2 to 80 characters).' });
      return;
    }
    if (!capacityValid) {
      setProfileFeedback({ type: 'error', text: 'Capacity must be a whole number between 1 and 200 story points.' });
      return;
    }
    setSavingProfile(true);
    try {
      const response = await api.put<ProfileData>('/users/me', {
        fullName: normalizedName,
        capacityPoints: capacityNumber,
      });
      formEditedRef.current = false;
      applyProfile(response.data);
      setProfileFeedback({ type: 'success', text: 'Profile saved.' });
    } catch (err: any) {
      setProfileFeedback({
        type: 'error',
        text: err.response?.data?.error || err.response?.data?.message || 'Could not save your profile. Try again.',
      });
    } finally {
      setSavingProfile(false);
    }
  };

  const memberSince = useMemo(() => {
    if (!profile?.createdAt) return null;
    const date = new Date(profile.createdAt);
    if (Number.isNaN(date.getTime())) return null;
    return date.toLocaleDateString(undefined, { month: 'long', year: 'numeric' });
  }, [profile?.createdAt]);

  /* ---------------- Security ---------------- */

  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [savingPassword, setSavingPassword] = useState(false);
  const [passwordFeedback, setPasswordFeedback] = useState<Feedback | null>(null);

  const handleChangePassword = async (event: React.FormEvent) => {
    event.preventDefault();
    setPasswordFeedback(null);
    if (!currentPassword || !newPassword || !confirmPassword) {
      setPasswordFeedback({ type: 'error', text: 'Fill in your current password and the new password twice.' });
      return;
    }
    if (newPassword.length < 8) {
      setPasswordFeedback({ type: 'error', text: 'New password must have at least 8 characters.' });
      return;
    }
    if (newPassword === currentPassword) {
      setPasswordFeedback({ type: 'error', text: 'New password must be different from the current password.' });
      return;
    }
    if (newPassword !== confirmPassword) {
      setPasswordFeedback({ type: 'error', text: 'The new passwords do not match.' });
      return;
    }
    setSavingPassword(true);
    try {
      await api.put('/users/me/password', { currentPassword, newPassword });
      setCurrentPassword('');
      setNewPassword('');
      setConfirmPassword('');
      setPasswordFeedback({ type: 'success', text: 'Password changed. Use it the next time you sign in.' });
    } catch (err: any) {
      setPasswordFeedback({
        type: 'error',
        text: err.response?.data?.error || err.response?.data?.message || 'Could not change your password. Try again.',
      });
    } finally {
      setSavingPassword(false);
    }
  };

  /* ---------------- Shared ---------------- */

  const displayName = profile?.fullName || user?.fullName || '';
  const displayEmail = profile?.email || user?.email || '';
  const initial = (displayName || displayEmail || 'U').charAt(0).toUpperCase();
  const isAdministrator = profile?.role === 'ADMINISTRATOR';

  const header = (
    <header className="card relative overflow-hidden p-5 sm:p-6">
      <div className="pointer-events-none absolute -right-16 -top-24 h-56 w-56 rounded-full bg-brand-soft blur-3xl" />
      <div className="relative flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <p className="label-xs">Account</p>
          <h1 className="mt-1 font-display text-2xl font-semibold tracking-tight text-ink">Profile and settings</h1>
          <p className="mt-1.5 max-w-xl text-xs leading-relaxed text-ink-soft">
            Manage how you appear, how you sign in and how BoostUP looks on this device.
          </p>
        </div>
        <div className="flex items-center gap-2.5 rounded-xl border border-line bg-surface-2 px-3.5 py-2.5">
          <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-gradient-to-br from-brand to-[#f6b544] text-xs font-bold uppercase text-white">
            {initial}
          </span>
          <div className="min-w-0">
            <p className="max-w-[180px] truncate text-xs font-semibold text-ink">{displayName}</p>
            <p className="max-w-[180px] truncate text-[10px] text-ink-faint">{displayEmail}</p>
          </div>
        </div>
      </div>
    </header>
  );

  if (!profile) {
    return (
      <div className="mx-auto max-w-5xl animate-rise space-y-5">
        {header}
        <div className="card p-8 text-center">
          {loadingProfile ? (
            <div className="flex items-center justify-center gap-2 text-xs text-ink-faint">
              <Loader2 size={15} className="animate-spin" />
              Loading your profile…
            </div>
          ) : (
            <>
              <AlertTriangle size={22} className="mx-auto mb-2 text-danger" />
              <p className="text-xs text-ink-soft">{profileLoadError || 'Could not load your profile.'}</p>
              <button type="button" onClick={() => void loadProfile()} className="btn-quiet mt-4">
                Try again
              </button>
            </>
          )}
        </div>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-5xl animate-rise space-y-5">
      {header}

      <div className="grid items-start gap-5 lg:grid-cols-[230px_minmax(0,1fr)]">
        <nav aria-label="Settings sections" className="card flex gap-1 overflow-x-auto p-1.5 lg:sticky lg:top-0 lg:flex-col lg:p-2">
          {SECTIONS.map(section => {
            const Icon = section.icon;
            const active = activeSection === section.key;
            return (
              <button
                key={section.key}
                type="button"
                onClick={() => setSearchParams({ tab: section.key }, { replace: true })}
                aria-current={active ? 'page' : undefined}
                className={`flex shrink-0 items-center gap-2.5 rounded-lg px-3 py-2 text-left text-xs font-semibold transition lg:w-full ${
                  active ? 'bg-brand-soft text-brand' : 'text-ink-soft hover:bg-surface-2 hover:text-ink'
                }`}
              >
                <Icon size={15} className={active ? 'text-brand' : 'text-ink-faint'} />
                <span className="flex flex-col leading-tight">
                  <span>{section.label}</span>
                  <span className="hidden text-[10px] font-normal text-ink-faint lg:block">{section.hint}</span>
                </span>
              </button>
            );
          })}
        </nav>

        <div className="min-w-0">
          {activeSection === 'profile' && (
            <section className="card overflow-hidden">
              <div className="border-b border-line bg-surface-2 px-5 py-4">
                <h2 className="font-display text-lg font-semibold text-ink">Profile</h2>
                <p className="mt-0.5 text-[11px] text-ink-faint">
                  Your name and how much work you can take in a sprint.
                </p>
              </div>

              <div className="space-y-6 p-5">
                <div className="flex flex-wrap items-center gap-4">
                  <span className="flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl bg-gradient-to-br from-brand to-[#f6b544] text-xl font-bold text-white">
                    {initial}
                  </span>
                  <div className="min-w-0">
                    <p className="truncate text-sm font-semibold text-ink">{profile.fullName}</p>
                    <p className="truncate text-xs text-ink-soft">{profile.email}</p>
                    <div className="mt-2 flex flex-wrap items-center gap-1.5">
                      <span
                        className={`chip uppercase ${
                          isAdministrator
                            ? 'border-brand/25 bg-brand-soft text-brand'
                            : 'border-leaf/25 bg-leaf-soft text-leaf'
                        }`}
                      >
                        {isAdministrator && <ShieldCheck size={11} />}
                        {profile.role}
                      </span>
                      <span className="chip border-line bg-surface-2 text-ink-soft tnum">{profile.capacityPoints} SP per sprint</span>
                    </div>
                  </div>
                </div>

                <dl className="grid gap-3 sm:grid-cols-3">
                  <div className="min-w-0 rounded-xl border border-line bg-surface-2 px-3.5 py-3">
                    <dt className="label-xs">Email</dt>
                    <dd className="mt-1 flex items-center gap-1.5 text-xs font-medium text-ink">
                      <Mail size={12} className="shrink-0 text-ink-faint" />
                      <span className="truncate" title={profile.email}>
                        {profile.email}
                      </span>
                    </dd>
                  </div>
                  <div className="min-w-0 rounded-xl border border-line bg-surface-2 px-3.5 py-3">
                    <dt className="label-xs">Platform role</dt>
                    <dd className="mt-1 truncate text-xs font-medium text-ink">{profile.role}</dd>
                  </div>
                  <div className="min-w-0 rounded-xl border border-line bg-surface-2 px-3.5 py-3">
                    <dt className="label-xs">Member since</dt>
                    <dd className="mt-1 truncate text-xs font-medium text-ink tnum">{memberSince ?? '—'}</dd>
                  </div>
                </dl>

                {profileLoadError && (
                  <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-danger/30 bg-danger-soft px-3 py-2 text-xs text-danger">
                    <span className="flex items-start gap-2">
                      <AlertTriangle size={14} className="mt-0.5 shrink-0" />
                      {profileLoadError} Showing saved details.
                    </span>
                    <button type="button" onClick={() => void loadProfile()} className="font-semibold underline">
                      Try again
                    </button>
                  </div>
                )}

                <form onSubmit={handleSaveProfile} noValidate className="space-y-4 border-t border-line pt-5">
                  <div className="grid gap-4 sm:grid-cols-2">
                    <div className="space-y-1.5">
                      <label htmlFor="settings-full-name" className="label-xs">
                        Full name
                      </label>
                      <input
                        id="settings-full-name"
                        type="text"
                        value={fullName}
                        maxLength={80}
                        onChange={event => {
                          formEditedRef.current = true;
                          setFullName(event.target.value);
                          setProfileFeedback(null);
                        }}
                        placeholder="Your full name"
                        className="input"
                      />
                    </div>
                    <div className="space-y-1.5">
                      <label htmlFor="settings-capacity" className="label-xs">
                        Capacity per sprint (SP)
                      </label>
                      <input
                        id="settings-capacity"
                        type="number"
                        inputMode="numeric"
                        min={1}
                        max={200}
                        step={1}
                        value={capacity}
                        onChange={event => {
                          formEditedRef.current = true;
                          setCapacity(event.target.value);
                          setProfileFeedback(null);
                        }}
                        className="input tnum"
                      />
                      <p className="text-[10px] text-ink-faint">
                        Story points you can take in one sprint. Used to score workload balance.
                      </p>
                    </div>
                  </div>

                  <div className="flex flex-wrap items-center justify-between gap-3 border-t border-line pt-5">
                    <div className="min-w-0 flex-1">
                      <FeedbackBanner feedback={profileFeedback} />
                    </div>
                    <button type="submit" disabled={savingProfile || !profileDirty} className="btn-primary shrink-0">
                      {savingProfile ? <Loader2 size={14} className="animate-spin" /> : <Check size={14} />}
                      Save profile
                    </button>
                  </div>
                </form>
              </div>
            </section>
          )}

          {activeSection === 'security' && (
            <section className="card overflow-hidden">
              <div className="border-b border-line bg-surface-2 px-5 py-4">
                <h2 className="font-display text-lg font-semibold text-ink">Security</h2>
                <p className="mt-0.5 text-[11px] text-ink-faint">Change the password you use to sign in.</p>
              </div>

              <form onSubmit={handleChangePassword} noValidate className="space-y-4 p-5">
                <PasswordField
                  id="settings-current-password"
                  label="Current password"
                  value={currentPassword}
                  onChange={value => {
                    setCurrentPassword(value);
                    setPasswordFeedback(null);
                  }}
                  autoComplete="current-password"
                  placeholder="Your current password"
                />

                <div className="grid gap-4 sm:grid-cols-2">
                  <PasswordField
                    id="settings-new-password"
                    label="New password"
                    value={newPassword}
                    onChange={value => {
                      setNewPassword(value);
                      setPasswordFeedback(null);
                    }}
                    autoComplete="new-password"
                    placeholder="At least 8 characters"
                    helper="At least 8 characters. Use a password you do not use elsewhere."
                  />
                  <PasswordField
                    id="settings-confirm-password"
                    label="Confirm new password"
                    value={confirmPassword}
                    onChange={value => {
                      setConfirmPassword(value);
                      setPasswordFeedback(null);
                    }}
                    autoComplete="new-password"
                    placeholder="Repeat the new password"
                  />
                </div>

                <FeedbackBanner feedback={passwordFeedback} />

                <div className="flex flex-wrap items-center justify-between gap-3 border-t border-line pt-4">
                  <p className="text-[10px] text-ink-faint">
                    You stay signed in on this device after the change.
                  </p>
                  <button
                    type="submit"
                    disabled={savingPassword || !currentPassword || !newPassword || !confirmPassword}
                    className="btn-primary"
                  >
                    {savingPassword ? <Loader2 size={14} className="animate-spin" /> : <LockKeyhole size={14} />}
                    Update password
                  </button>
                </div>
              </form>
            </section>
          )}

          {activeSection === 'appearance' && (
            <section className="card overflow-hidden">
              <div className="border-b border-line bg-surface-2 px-5 py-4">
                <h2 className="font-display text-lg font-semibold text-ink">Appearance</h2>
                <p className="mt-0.5 text-[11px] text-ink-faint">Choose how BoostUP looks on this device.</p>
              </div>

              <div className="space-y-4 p-5">
                <div role="radiogroup" aria-label="Theme" className="grid gap-4 sm:grid-cols-2">
                  {(['light', 'dark'] as const).map(mode => {
                    const active = theme === mode;
                    const Icon = mode === 'light' ? Sun : Moon;
                    return (
                      <button
                        key={mode}
                        type="button"
                        role="radio"
                        aria-checked={active}
                        onClick={() => setTheme(mode)}
                        className={`rounded-xl border p-3 text-left transition ${
                          active
                            ? 'border-brand bg-brand-soft/30 ring-2 ring-brand/20'
                            : 'border-line bg-surface hover:border-line-strong'
                        }`}
                      >
                        <ThemePreview mode={mode} />
                        <div className="mt-3 flex items-center justify-between gap-2">
                          <span className="flex items-center gap-2 text-xs font-semibold text-ink">
                            <Icon size={14} className={active ? 'text-brand' : 'text-ink-faint'} />
                            {mode === 'light' ? 'Light' : 'Dark'}
                          </span>
                          {active && (
                            <span className="chip border-brand/25 bg-brand-soft text-brand">
                              <Check size={11} />
                              In use
                            </span>
                          )}
                        </div>
                        <p className="mt-1 text-[10px] leading-relaxed text-ink-faint">
                          {mode === 'light'
                            ? 'Warm paper surfaces. The BoostUP default.'
                            : 'Warm charcoal surfaces for low light.'}
                        </p>
                      </button>
                    );
                  })}
                </div>

                <p className="rounded-lg border border-line bg-surface-2 px-3 py-2 text-[10px] leading-relaxed text-ink-faint">
                  The theme is saved in this browser only. It does not change what other people see.
                </p>
              </div>
            </section>
          )}
        </div>
      </div>
    </div>
  );
};

export default Settings;
