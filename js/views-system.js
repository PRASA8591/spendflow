/**
 * PrasaTek SpendFlow — System, Profile, Settings, Security & Android-Only Bridge Views
 */

import { ANDROID_BANK_SOURCES, APP_META, DEFAULT_PROFILE_ID, FIRESTORE_DATABASE_ID, FIREBASE_CONFIG, PROFILE_TYPES } from './config.js';
import {
  deleteAllCloudUserData,
  formatVerificationCooldown,
  getOtpExpiryRemaining,
  getVerificationCooldownRemaining,
  isOtpRequestInFlight,
  isOtpVerifyInFlight,
  isVerificationRequestInFlight,
  refreshAuthClaims,
  refreshEmailVerificationStatus,
  requestEmailOtp,
  saveFinanceProfile,
  saveNotificationSettings,
  sendVerificationEmailWithCooldown,
  updateUserProfile,
  upgradeGuestWithEmail,
  upgradeGuestWithGoogle,
  verifyEmailOtp
} from './firebase-service.js';
import { getBaseCurrency, notify, pushToast, state } from './state.js';
import { el } from './utils.js';

let otpDraftCode = '';
let lastOtpDraftUid = '';

// ---------- Notification Source Mapping (Honest Android-Only Notice) ----------

export function renderSourceMapping() {
  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'banner banner-amber' }, [
      el('div', {}, [
        el('div', { className: 'fw-700', text: 'Available Exclusively in the Android App' }),
        el('div', { className: 'text-sm mt-1', text: 'Android NotificationListenerService, bank app package detection, custom regex alert parsing, and local notification diagnostics require native Android OS access. Browsers cannot read device notifications for security reasons.' })
      ])
    ]),
    el('div', { className: 'card' }, [
      el('h2', { className: 'card-title mb-3', text: 'Supported Sri Lankan & Global Sources (Android App)' }),
      el('div', {}, ANDROID_BANK_SOURCES.map((s) => el('div', { className: 'list-row' }, [
        el('div', {}, [
          el('div', { className: 'fw-600', text: s.name }),
          el('div', { className: 'text-xs text-muted mono', text: s.pkg })
        ]),
        el('span', { className: 'pill pill-muted', text: s.region })
      ])))
    ])
  ]);
}

// ---------- Review Transactions (Honest Android-Only Notice) ----------

export function renderReviewQueue() {
  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'banner banner-info' }, [
      el('div', {}, [
        el('div', { className: 'fw-700', text: 'Pending Notification Review Queue — Android Only' }),
        el('div', { className: 'text-sm mt-1', text: 'By design, raw and pending bank alert detections stay 100% private inside the Android device\'s local Room SQLite database and are never uploaded to Firestore. Once you approve a transaction on Android, it syncs automatically to this Web App under Transactions.' })
      ])
    ]),
    el('div', { className: 'card flex-col gap-3' }, [
      el('h2', { className: 'card-title', text: 'How Android → Web Sync Works for Detected Alerts' }),
      el('ol', { className: 'text-sm text-muted', style: { margin: 0, paddingLeft: '20px', display: 'grid', gap: '6px' } }, [
        el('li', { text: 'Android detects a banking alert locally using opt-in Notification Access (OTPs & promos rejected).' }),
        el('li', { text: 'The entry sits in the Android Review Queue without affecting balances or uploading raw text.' }),
        el('li', { text: 'After you verify and tap Approve on Android, the clean ledger transaction syncs to Firestore.' }),
        el('li', { text: 'This Web App updates automatically in real time via your authenticated UID listener.' })
      ])
    ])
  ]);
}

// ---------- Profile ----------

export function renderProfile(actions) {
  const user = state.user;
  const profile = state.profile;
  const isGuest = Boolean(user?.isAnonymous);
  const currentUid = user?.uid || '';
  if (currentUid !== lastOtpDraftUid || (!state.otpChallengeId && !state.otpVerifyInFlight && state.otpVerified)) {
    otpDraftCode = '';
    lastOtpDraftUid = currentUid;
  }
  const nameInput = el('input', { className: 'input', value: profile?.displayName || user?.displayName || '', maxlength: '80', autocomplete: 'name' });

  const guestEmail = el('input', { className: 'input', type: 'email', placeholder: 'you@example.com', autocomplete: 'email' });
  const guestPass = el('input', { className: 'input', type: 'password', placeholder: 'New password (min 6 chars)', autocomplete: 'new-password' });

  const workspaces = [
    { id: DEFAULT_PROFILE_ID, name: 'Personal (Default)', profileType: 'personal', defaultCurrency: getBaseCurrency(), builtIn: true },
    ...state.financeProfiles.filter((fp) => !fp.deleted && fp.id !== DEFAULT_PROFILE_ID)
  ];

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'card flex-col gap-3' }, [
      el('div', { className: 'flex items-center gap-3 wrap' }, [
        el('div', {
          className: 'avatar-dot',
          style: { background: '#047857', width: '54px', height: '54px', fontSize: '1.2rem' },
          text: (profile?.displayName || user?.email || 'U').slice(0, 1).toUpperCase()
        }),
        el('div', { className: 'grow' }, [
          el('div', { className: 'flex items-center gap-2 wrap' }, [
            el('div', { className: 'fw-800', style: { fontSize: '1.15rem' }, text: profile?.displayName || 'PrasaTek SpendFlow User' }),
            el('span', { className: `pill ${state.isSuperAdmin ? 'pill-amber' : 'pill-emerald'}`, text: state.isSuperAdmin ? 'SUPER ADMIN' : 'NORMAL USER' })
          ]),
          el('div', { className: 'text-sm text-muted', text: isGuest ? 'Guest Session (Temporary)' : (user?.email || 'Signed In') }),
          el('div', { className: 'text-xs text-muted mono mt-1', text: `UID: ${user?.uid || '—'}` })
        ]),
        el('div', { className: 'flex gap-2 wrap' }, [
          el('button', {
            className: 'btn btn-outline btn-sm',
            text: 'Re-verify Role',
            onClick: async () => {
              try {
                const info = await refreshAuthClaims();
                pushToast(`Verified role: ${info.isSuperAdmin ? 'SUPER ADMIN' : 'NORMAL USER'}`);
                if (info.isSuperAdmin) actions.navigate('admin');
                else if (state.route === 'admin') actions.navigate('dashboard');
              } catch (err) { pushToast(err.message, 'error'); }
            }
          })
        ])
      ]),
      el('div', { className: 'form-grid mt-2' }, [
        el('div', { className: 'field' }, [el('label', { text: 'Display Name' }), nameInput]),
        el('div', { className: 'field', style: { justifyContent: 'flex-end' } }, [
          el('button', {
            className: 'btn btn-primary',
            text: 'Save Display Name',
            onClick: async () => {
              try {
                await updateUserProfile({ displayName: nameInput.value });
                pushToast('Profile updated');
              } catch (err) { pushToast(err.message, 'error'); }
            }
          })
        ])
      ])
    ]),
    !isGuest && user?.email ? (() => {
      const rem = getVerificationCooldownRemaining();
      const linkBusy = isVerificationRequestInFlight();
      const otpBusy = isOtpRequestInFlight();
      const verifyBusy = isOtpVerifyInFlight();
      const anyBusy = linkBusy || otpBusy;
      const expiryRem = getOtpExpiryRemaining();
      const otpBtnLabel = otpBusy
        ? 'Sending…'
        : rem > 0
          ? `Resend Code in ${formatVerificationCooldown(rem)}`
          : state.otpChallengeId
            ? 'Resend Verification Code'
            : 'Send Verification Code';
      const linkBtnLabel = linkBusy
        ? 'Sending…'
        : rem > 0
          ? `Resend in ${formatVerificationCooldown(rem)}`
          : 'Send Verification Link';
      const otpInput = el('input', {
        type: 'text',
        className: 'input otp-code-input',
        inputmode: 'numeric',
        autocomplete: 'one-time-code',
        maxlength: '6',
        placeholder: '000000',
        value: otpDraftCode,
        'aria-label': '6-digit verification code',
        'data-focus-id': 'otp_code_input',
        disabled: verifyBusy
      });
      otpInput.addEventListener('input', () => {
        otpInput.value = otpInput.value.replace(/\D+/g, '').slice(0, 6);
        otpDraftCode = otpInput.value;
      });

      const otpForm = el('form', {
        className: 'otp-verify-box',
        onSubmit: async (e) => {
          e.preventDefault();
          const submitBtn = e.currentTarget.querySelector('button[type="submit"]');
          if (verifyBusy || isOtpVerifyInFlight()) return;
          if (submitBtn) {
            submitBtn.disabled = true;
            submitBtn.textContent = 'Verifying…';
          }
          try {
            const data = await verifyEmailOtp(state.otpChallengeId, otpInput.value);
            otpDraftCode = '';
            pushToast(data?.message || 'Email verified successfully!');
          } catch (err) {
            pushToast(err.message, 'error');
            if (submitBtn) {
              submitBtn.disabled = false;
              submitBtn.textContent = 'Verify Code';
            }
          }
        }
      }, [
        el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
          el('label', { className: 'fw-700 text-sm', text: 'Enter 6-digit verification code' }),
          el('span', {
            className: 'text-xs text-muted mono',
            'data-otp-expiry': 'profile',
            text: state.otpChallengeId
              ? (expiryRem > 0 ? `Expires in ${formatVerificationCooldown(expiryRem)}` : 'Code expired — resend')
              : 'Request a code to begin'
          })
        ]),
        el('div', { className: 'otp-form-row' }, [
          otpInput,
          el('button', {
            type: 'submit',
            className: 'btn btn-primary btn-sm',
            disabled: verifyBusy || !state.otpChallengeId,
            text: verifyBusy ? 'Verifying…' : 'Verify Code'
          })
        ])
      ]);

      return el('div', { className: 'card flex-col gap-3' }, [
        el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
          el('div', {}, [
            el('h2', { className: 'card-title', text: 'Email Verification Status' }),
            el('div', { className: 'text-sm text-muted', text: user.email })
          ]),
          el('span', {
            className: `pill ${state.emailVerified ? 'pill-emerald' : state.otpVerified ? 'pill-info' : 'pill-amber'}`,
            text: state.emailVerified ? 'Verified' : state.otpVerified ? 'Code Verified' : 'Unverified'
          })
        ]),
        el('p', {
          className: 'text-sm text-muted',
          style: { margin: 0 },
          text: state.emailVerified
            ? 'Your email address is verified and ready for secure account recovery.'
            : 'Send a 6-digit verification code to your email (check spam/junk folder), then enter it below to verify your account.'
        }),
        !state.emailVerified && state.otpStatusMsg ? el('p', {
          className: 'verify-note success',
          text: state.otpStatusMsg
        }) : null,
        !state.emailVerified && (state.otpErrorMsg || state.emailLastError) ? el('p', {
          className: `verify-note ${state.emailRateLimited ? 'warn' : 'error'}`,
          text: state.otpErrorMsg || state.emailLastError
        }) : null,
        !state.emailVerified ? otpForm : null,
        el('div', { className: 'flex gap-2 wrap' }, [
          !state.emailVerified ? el('button', {
            type: 'button',
            className: 'btn btn-primary btn-sm',
            'data-otp-btn': 'profile',
            text: otpBtnLabel,
            disabled: anyBusy || rem > 0,
            onClick: async (e) => {
              const btn = e.currentTarget;
              if (btn.disabled || isOtpRequestInFlight() || isVerificationRequestInFlight()) return;
              btn.disabled = true;
              btn.textContent = 'Sending…';
              try {
                await requestEmailOtp();
                pushToast(`Verification code sent to ${user.email}. Check inbox & spam.`);
              } catch (err) {
                pushToast(err.message, err.rateLimited ? 'warn' : 'error');
              }
            }
          }) : null,
          !state.emailVerified ? el('button', {
            type: 'button',
            className: 'btn btn-outline btn-sm',
            'data-verify-btn': 'profile',
            text: linkBtnLabel,
            disabled: anyBusy || rem > 0,
            onClick: async (e) => {
              const btn = e.currentTarget;
              if (btn.disabled || isVerificationRequestInFlight() || isOtpRequestInFlight()) return;
              btn.disabled = true;
              btn.textContent = 'Sending…';
              try {
                const res = await sendVerificationEmailWithCooldown();
                pushToast(`Verification link requested for ${res.email}. Check inbox & spam.`);
              } catch (err) {
                pushToast(err.message, err.rateLimited ? 'warn' : 'error');
              }
            }
          }) : null,
          el('button', {
            type: 'button',
            className: 'btn btn-outline btn-sm',
            text: 'Refresh Status',
            onClick: async () => {
              try {
                const verified = await refreshEmailVerificationStatus();
                pushToast(verified ? 'Email verified successfully!' : 'Email is still unverified. Enter the code or click the link in your inbox first.', verified ? 'success' : 'warn');
              } catch (err) {
                pushToast(err.message, 'error');
              }
            }
          })
        ])
      ]);
    })() : null,
    isGuest ? el('div', { className: 'card flex-col gap-3', style: { borderColor: 'var(--accent)' } }, [
      el('h2', { className: 'card-title', text: 'Upgrade Guest Account (Keep All Data)' }),
      el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: 'Link an email/password or Google account to keep all your financial records synchronized between Web and Android permanently.' }),
      el('div', { className: 'form-grid' }, [
        el('div', { className: 'field' }, [el('label', { text: 'Email Address' }), guestEmail]),
        el('div', { className: 'field' }, [el('label', { text: 'Password' }), guestPass])
      ]),
      el('div', { className: 'flex gap-2 wrap' }, [
        el('button', {
          className: 'btn btn-primary',
          text: 'Link Email & Password',
          onClick: async () => {
            try {
              await upgradeGuestWithEmail(guestEmail.value, guestPass.value, nameInput.value);
              pushToast('Guest account upgraded successfully!');
            } catch (err) { pushToast(err.message, 'error'); }
          }
        }),
        el('button', {
          className: 'btn btn-outline',
          text: 'Link Google Account',
          onClick: async () => {
            try {
              await upgradeGuestWithGoogle();
              pushToast('Linked to Google account!');
            } catch (err) { pushToast(err.message, 'error'); }
          }
        })
      ])
    ]) : null,
    el('div', { className: 'card flex-col gap-3' }, [
      el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
        el('h2', { className: 'card-title', text: 'Finance Profiles / Workspaces' }),
        el('button', { className: 'btn btn-primary btn-sm', text: '+ Add Workspace', onClick: () => actions.openWorkspaceModal() })
      ]),
      el('div', {}, workspaces.map((fp) => el('div', { className: 'list-row wrap' }, [
        el('div', { className: 'grow' }, [
          el('div', { className: 'fw-700', text: fp.name }),
          el('div', { className: 'text-xs text-muted', text: `${PROFILE_TYPES.find((t) => t.value === fp.profileType)?.label || fp.profileType} • ${fp.defaultCurrency}` })
        ]),
        el('button', {
          className: `btn btn-sm ${state.activeProfileId === fp.id ? 'btn-primary' : 'btn-outline'}`,
          text: state.activeProfileId === fp.id ? 'Active' : 'Switch',
          onClick: () => {
            state.activeProfileId = fp.id;
            notify();
            pushToast(`Switched to workspace: ${fp.name}`);
          }
        })
      ])))
    ])
  ]);
}

// ---------- Settings ----------

export function renderSettings() {
  const theme = state.profile?.themeMode || state.theme || 'system';
  const ns = state.notificationSettings || {
    budgetAlertsEnabled: true,
    budgetThresholdPercent: 80,
    lowBalanceAlertsEnabled: true,
    lowBalanceThreshold: 100,
    dailySummaryEnabled: true,
    dailySummaryHour: 20,
    weeklySummaryEnabled: true,
    paymentRemindersEnabled: true,
    goalMilestonesEnabled: true,
    syncAlertsEnabled: true
  };

  const toggleRow = (label, desc, checked, onChange) => el('div', { className: 'list-row' }, [
    el('div', { className: 'grow' }, [
      el('div', { className: 'fw-600 text-sm', text: label }),
      el('div', { className: 'text-xs text-muted', text: desc })
    ]),
    el('input', { type: 'checkbox', checked, 'aria-label': label, style: { width: '20px', height: '20px', cursor: 'pointer' }, onChange: (e) => onChange(e.target.checked) })
  ]);

  const updateNS = async (patch) => {
    try {
      await saveNotificationSettings(patch);
      pushToast('Notification preferences synced');
    } catch (err) {
      pushToast(err.message, 'error');
    }
  };

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'card flex-col gap-3' }, [
      el('h2', { className: 'card-title', text: 'Appearance & Theme' }),
      el('div', { className: 'flex gap-2 wrap' }, ['system', 'light', 'dark'].map((mode) => el('button', {
        className: `btn ${theme === mode ? 'btn-primary' : 'btn-outline'}`,
        text: mode.charAt(0).toUpperCase() + mode.slice(1),
        onClick: async () => {
          state.theme = mode;
          localStorage.setItem('spendflow_theme', mode);
          applyTheme(mode);
          notify();
          try { await updateUserProfile({ themeMode: mode }); } catch {}
        }
      })))
    ]),
    el('div', { className: 'card' }, [
      el('h2', { className: 'card-title mb-2', text: 'Alert & Notification Preferences (Synced with Android)' }),
      el('p', { className: 'text-xs text-muted mb-3', style: { marginTop: 0 }, text: 'Background delivery runs natively on Android via WorkManager; changes saved here sync to your phone automatically.' }),
      toggleRow('Budget Threshold Warnings', `Warn when spending hits ${ns.budgetThresholdPercent}%`, ns.budgetAlertsEnabled, (v) => updateNS({ budgetAlertsEnabled: v })),
      toggleRow('Low Balance Alerts', `Alert below threshold (${ns.lowBalanceThreshold})`, ns.lowBalanceAlertsEnabled, (v) => updateNS({ lowBalanceAlertsEnabled: v })),
      toggleRow('Payment Reminders', 'Upcoming bills, subscriptions, and debt due dates', ns.paymentRemindersEnabled, (v) => updateNS({ paymentRemindersEnabled: v })),
      toggleRow('Savings Goal Milestones', 'Celebrate reaching savings targets', ns.goalMilestonesEnabled, (v) => updateNS({ goalMilestonesEnabled: v })),
      toggleRow('Daily Summary', `Evening recap at ${ns.dailySummaryHour}:00`, ns.dailySummaryEnabled, (v) => updateNS({ dailySummaryEnabled: v })),
      toggleRow('Weekly Summary', 'Weekly cashflow digest', ns.weeklySummaryEnabled, (v) => updateNS({ weeklySummaryEnabled: v }))
    ]),
    el('div', { className: 'card' }, [
      el('h2', { className: 'card-title mb-2', text: `About ${APP_META.name}` }),
      el('div', { className: 'text-sm text-muted flex-col gap-1' }, [
        el('div', { text: `${APP_META.tagline} • v${APP_META.version}` }),
        el('div', { text: `Developed by ${APP_META.developer}` }),
        el('div', { text: `Contact: ${APP_META.email} • ${APP_META.phone}` }),
        el('div', {}, [el('a', { href: APP_META.website, target: '_blank', rel: 'noopener noreferrer', text: APP_META.website })])
      ])
    ])
  ]);
}

// ---------- Security & Privacy ----------

export function renderSecurity() {
  const consented = Boolean(state.profile?.aiConsentGranted);
  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'card flex-col gap-2' }, [
      el('h2', { className: 'card-title', text: 'Cloud Architecture & Safeguards' }),
      el('div', { className: 'list-row' }, [el('span', { className: 'fw-600 text-sm', text: 'Shared Firebase Project' }), el('span', { className: 'mono text-xs text-muted', text: FIREBASE_CONFIG.projectId })]),
      el('div', { className: 'list-row' }, [el('span', { className: 'fw-600 text-sm', text: 'Firestore Named Database' }), el('span', { className: 'mono text-xs text-muted truncate', style: { maxWidth: '260px' }, text: FIRESTORE_DATABASE_ID })]),
      el('div', { className: 'list-row' }, [el('span', { className: 'fw-600 text-sm', text: 'Data Isolation' }), el('span', { className: 'pill pill-emerald', text: 'Strict UID Ownership Rules' })]),
      el('div', { className: 'list-row' }, [el('span', { className: 'fw-600 text-sm', text: 'AI API Secrets in Browser' }), el('span', { className: 'pill pill-emerald', text: 'None Exposed' })]),
      el('div', { className: 'list-row' }, [el('span', { className: 'fw-600 text-sm', text: 'Raw Bank Notifications' }), el('span', { className: 'pill pill-emerald', text: 'Android-Local Only' })]),
      el('div', { className: 'list-row' }, [el('span', { className: 'fw-600 text-sm', text: 'Sync Status' }), el('span', { className: 'text-sm text-muted', text: state.lastSyncedAt ? `Last synced ${new Date(state.lastSyncedAt).toLocaleString()}` : 'Waiting for sync…' })])
    ]),
    el('div', { className: 'card flex-col gap-3' }, [
      el('h2', { className: 'card-title', text: 'Native-Only Security Features' }),
      el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: 'BiometricPrompt app lock, Android home-screen widgets, camera receipt OCR, and NotificationListenerService run exclusively inside the native Android app for hardware-backed OS security.' }),
      el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
        el('span', { className: 'text-sm fw-600', text: `AI Context Consent: ${consented ? 'Granted' : 'Disabled'}` }),
        el('button', {
          className: 'btn btn-outline btn-sm',
          text: consented ? 'Revoke AI Consent' : 'Grant AI Consent',
          onClick: async () => {
            try { await updateUserProfile({ aiConsentGranted: !consented }); pushToast('Updated AI consent'); }
            catch (err) { pushToast(err.message, 'error'); }
          }
        })
      ])
    ]),
    el('div', { className: 'card flex-col gap-3', style: { borderColor: 'var(--danger)' } }, [
      el('h2', { className: 'card-title text-danger', text: 'Danger Zone' }),
      el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: 'Permanently delete all your synchronized cloud financial records under your UID. Local Android Room records are not wiped until you clear them on device.' }),
      el('button', {
        className: 'btn btn-danger',
        style: { alignSelf: 'flex-start' },
        text: 'Delete All My Cloud Records',
        onClick: async () => {
          if (!window.confirm('This permanently deletes ALL your cloud transactions, accounts, budgets, goals, and settings. Continue?')) return;
          try { await deleteAllCloudUserData(); }
          catch (err) { pushToast(err.message, 'error'); }
        }
      })
    ])
  ]);
}

export function applyTheme(mode) {
  const effective = mode === 'dark' || (mode === 'system' && window.matchMedia?.('(prefers-color-scheme: dark)').matches)
    ? 'dark'
    : 'light';
  document.documentElement.setAttribute('data-theme', effective);
}
