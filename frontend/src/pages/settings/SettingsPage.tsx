import React, { useState } from 'react';
import { useNotifications } from '../../context/NotificationContext';
import { Bell, Cpu, Sparkles } from 'lucide-react';

export const SettingsPage: React.FC = () => {
  const [toastAlerts, setToastAlerts] = useState<boolean>(
    () => localStorage.getItem('resolvex_toast_enabled') !== 'false'
  );
  const { showToast } = useNotifications();

  const handleSave = () => {
    localStorage.setItem('resolvex_toast_enabled', String(toastAlerts));
    showToast('Preferences Saved', 'Notification display preferences saved to this browser', 'success');
  };

  return (
    <div className="max-w-4xl mx-auto space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900 tracking-tight">System &amp; Platform Preferences</h1>
        <p className="text-xs text-slate-500 mt-1">Manage client alert settings and inspect active backend engine policies</p>
      </div>

      <div className="bg-white rounded-xl border border-slate-200 shadow-sm p-6 space-y-6">
        <div>
          <h3 className="text-sm font-bold text-slate-900 mb-1 flex items-center">
            <Bell className="w-4 h-4 mr-2 text-indigo-600" /> Client Notifications &amp; WebSocket Alerts
          </h3>
          <p className="text-xs text-slate-500">Controls real-time STOMP push toast banners in this browser session</p>

          <div className="mt-4 space-y-3">
            <label className="flex items-center justify-between p-3 rounded-lg border border-slate-100 bg-slate-50/50 cursor-pointer">
              <div>
                <span className="text-xs font-semibold text-slate-900 block">Real-time Toast Popups</span>
                <span className="text-[11px] text-slate-500">
                  Display live toast banners on assignment changes, new comments, and SLA escalations.
                </span>
              </div>
              <input
                type="checkbox"
                checked={toastAlerts}
                onChange={(e) => setToastAlerts(e.target.checked)}
                className="rounded text-indigo-600 focus:ring-indigo-500 h-4 w-4"
              />
            </label>
          </div>
        </div>

        <div className="pt-4 border-t border-slate-100">
          <h3 className="text-sm font-bold text-slate-900 mb-1 flex items-center">
            <Cpu className="w-4 h-4 mr-2 text-indigo-600" /> Server Automation Engines (Read-Only Status)
          </h3>
          <p className="text-xs text-slate-500">Managed by backend Spring Boot services</p>

          <div className="mt-4 grid grid-cols-1 md:grid-cols-2 gap-3">
            <div className="p-3 rounded-lg border border-slate-100 bg-slate-50/50">
              <div className="flex items-center justify-between mb-1">
                <span className="text-xs font-semibold text-slate-900">Automated Workload Routing</span>
                <span className="px-2 py-0.5 rounded bg-emerald-100 text-emerald-800 text-[10px] font-semibold">Active</span>
              </div>
              <p className="text-[11px] text-slate-500">
                Selects active support staff in the target team/department with lowest active ticket count (deterministic ID tie-breaker).
              </p>
            </div>

            <div className="p-3 rounded-lg border border-slate-100 bg-slate-50/50">
              <div className="flex items-center justify-between mb-1">
                <span className="text-xs font-semibold text-slate-900">Scheduled SLA Breach Monitor</span>
                <span className="px-2 py-0.5 rounded bg-emerald-100 text-emerald-800 text-[10px] font-semibold">Every 60s</span>
              </div>
              <p className="text-[11px] text-slate-500">
                Flags overdue tickets and escalates them to department managers with idempotent duplicate protection.
              </p>
            </div>
          </div>
        </div>

        <div className="pt-4 border-t border-slate-100">
          <h3 className="text-sm font-bold text-slate-900 mb-1 flex items-center">
            <Sparkles className="w-4 h-4 mr-2 text-indigo-600" /> AI Classification Integration
          </h3>
          <p className="text-xs text-slate-500">Optional Google Gemini API integration with local heuristic fallback</p>

          <div className="mt-4 p-4 rounded-lg bg-indigo-50/50 border border-indigo-100 space-y-2">
            <div className="flex items-center justify-between text-xs font-semibold text-indigo-900">
              <span>Built-in Keyword Heuristic Engine</span>
              <span className="px-2 py-0.5 rounded bg-indigo-200/60 text-indigo-800 text-[10px]">Always Available</span>
            </div>
            <p className="text-xs text-slate-600 leading-relaxed">
              When <code className="bg-white px-1.5 py-0.5 rounded border border-indigo-200">GEMINI_API_KEY</code> is set on the backend, ticket triage queries Gemini; otherwise it runs the embedded keyword heuristic classifier locally without external credentials.
            </p>
          </div>
        </div>

        <div className="pt-4 flex justify-end">
          <button
            onClick={handleSave}
            className="px-5 py-2 text-xs font-semibold text-white bg-indigo-600 hover:bg-indigo-700 rounded-lg shadow-sm"
          >
            Save Browser Preferences
          </button>
        </div>
      </div>
    </div>
  );
};
