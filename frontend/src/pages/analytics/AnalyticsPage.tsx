import React, { useEffect, useState } from 'react';
import { dashboardService } from '../../services/dashboardService';
import { useAuth } from '../../context/AuthContext';
import { AdminDashboardData, ManagerDashboardData, ChartDataPoint } from '../../types';
import { Download } from 'lucide-react';
import {
  ResponsiveContainer,
  BarChart,
  Bar,
  XAxis,
  YAxis,
  Tooltip,
  Cell,
  AreaChart,
  Area,
} from 'recharts';

const STATUS_COLORS: Record<string, string> = {
  OPEN: '#3b82f6',
  ASSIGNED: '#6366f1',
  IN_PROGRESS: '#f59e0b',
  ON_HOLD: '#ea580c',
  RESOLVED: '#10b981',
  CLOSED: '#64748b',
  REOPENED: '#ef4444',
};

const PRIORITY_COLORS: Record<string, string> = {
  LOW: '#94a3b8',
  MEDIUM: '#38bdf8',
  HIGH: '#f97316',
  CRITICAL: '#ef4444',
};

interface NormalizedAnalytics {
  totalVolume: number;
  slaComplianceRate: number;
  resolvedCount: number;
  overdueCount: number;
  ticketsByStatus: ChartDataPoint[];
  ticketsByPriority: ChartDataPoint[];
  ticketsTrend?: ChartDataPoint[];
  rawExport: AdminDashboardData | ManagerDashboardData;
  scopeLabel: string;
}

export const AnalyticsPage: React.FC = () => {
  const [analytics, setAnalytics] = useState<NormalizedAnalytics | null>(null);
  const [loading, setLoading] = useState(true);
  const { user } = useAuth();

  useEffect(() => {
    const load = async () => {
      try {
        if (user?.role === 'ADMIN') {
          const res = await dashboardService.getAdminDashboard();
          setAnalytics({
            totalVolume: res.totalTickets,
            slaComplianceRate: res.slaComplianceRate,
            resolvedCount: res.resolvedTickets,
            overdueCount: res.overdueTickets,
            ticketsByStatus: res.ticketsByStatus,
            ticketsByPriority: res.ticketsByPriority,
            ticketsTrend: res.ticketsTrend,
            rawExport: res,
            scopeLabel: 'Enterprise-wide ledger metrics',
          });
        } else {
          const res = await dashboardService.getManagerDashboard();
          setAnalytics({
            totalVolume: res.teamActiveTickets + res.teamResolvedTickets,
            slaComplianceRate: res.slaCompliancePercentage,
            resolvedCount: res.teamResolvedTickets,
            overdueCount: res.teamOverdueTickets,
            ticketsByStatus: res.ticketsByStatus,
            ticketsByPriority: res.ticketsByPriority,
            rawExport: res,
            scopeLabel: 'Department-scoped metrics',
          });
        }
      } catch (err) {
        console.error('Failed to load analytics:', err);
      } finally {
        setLoading(false);
      }
    };
    load();
  }, [user?.role]);

  const handleExportReport = () => {
    if (!analytics) return;
    const jsonStr = JSON.stringify(analytics.rawExport, null, 2);
    const blob = new Blob([jsonStr], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `resolvex-analytics-${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
  };

  if (loading) {
    return (
      <div className="flex items-center justify-center h-96">
        <div className="w-8 h-8 border-4 border-indigo-600 border-t-transparent rounded-full animate-spin"></div>
      </div>
    );
  }

  if (!analytics) {
    return (
      <div className="bg-white rounded-xl border border-slate-200 p-12 text-center text-xs text-slate-500">
        Unable to load analytics data.
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold text-slate-900 tracking-tight">Business Intelligence &amp; Analytics</h1>
          <p className="text-xs text-slate-500 mt-1">
            {analytics.scopeLabel} — SLA fulfillment performance and ticket distribution
          </p>
        </div>
        <button
          onClick={handleExportReport}
          className="inline-flex items-center px-4 py-2 text-xs font-semibold text-slate-700 bg-white border border-slate-200 rounded-lg hover:bg-slate-50 shadow-sm"
        >
          <Download className="w-3.5 h-3.5 mr-1.5" /> Export Telemetry Report
        </button>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-4 gap-4">
        <div className="p-4 bg-white rounded-xl border border-slate-200 shadow-sm">
          <span className="text-xs font-semibold text-slate-400 uppercase tracking-wider block">Total Volume</span>
          <p className="mt-1 text-2xl font-bold text-slate-900">{analytics.totalVolume}</p>
          <span className="text-[11px] text-emerald-600 font-medium">{analytics.scopeLabel}</span>
        </div>

        <div className="p-4 bg-white rounded-xl border border-slate-200 shadow-sm">
          <span className="text-xs font-semibold text-slate-400 uppercase tracking-wider block">SLA Compliance</span>
          <p className="mt-1 text-2xl font-bold text-emerald-600">{analytics.slaComplianceRate}%</p>
          <span className="text-[11px] text-slate-400">Target threshold &gt;= 90%</span>
        </div>

        <div className="p-4 bg-white rounded-xl border border-slate-200 shadow-sm">
          <span className="text-xs font-semibold text-slate-400 uppercase tracking-wider block">Total Resolution</span>
          <p className="mt-1 text-2xl font-bold text-indigo-600">{analytics.resolvedCount}</p>
          <span className="text-[11px] text-slate-400">Successful fixes</span>
        </div>

        <div className="p-4 bg-white rounded-xl border border-slate-200 shadow-sm">
          <span className="text-xs font-semibold text-slate-400 uppercase tracking-wider block">Breaches Flagged</span>
          <p className="mt-1 text-2xl font-bold text-red-600">{analytics.overdueCount}</p>
          <span className="text-[11px] text-slate-400">Escalated to management</span>
        </div>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        {analytics.ticketsTrend ? (
          <div className="p-5 bg-white rounded-xl border border-slate-200 shadow-sm">
            <h3 className="text-sm font-bold text-slate-900 mb-4">Inflow Trajectory (Last 7 Days)</h3>
            <div className="h-72">
              <ResponsiveContainer width="100%" height="100%">
                <AreaChart data={analytics.ticketsTrend}>
                  <defs>
                    <linearGradient id="areaColor" x1="0" y1="0" x2="0" y2="1">
                      <stop offset="5%" stopColor="#4f46e5" stopOpacity={0.6} />
                      <stop offset="95%" stopColor="#4f46e5" stopOpacity={0} />
                    </linearGradient>
                  </defs>
                  <XAxis dataKey="name" tick={{ fontSize: 11 }} />
                  <YAxis allowDecimals={false} tick={{ fontSize: 11 }} />
                  <Tooltip />
                  <Area type="monotone" dataKey="value" stroke="#4f46e5" strokeWidth={2.5} fill="url(#areaColor)" />
                </AreaChart>
              </ResponsiveContainer>
            </div>
          </div>
        ) : (
          <div className="p-5 bg-white rounded-xl border border-slate-200 shadow-sm">
            <h3 className="text-sm font-bold text-slate-900 mb-4">Volume Distribution by Priority</h3>
            <div className="h-72">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={analytics.ticketsByPriority}>
                  <XAxis dataKey="name" tick={{ fontSize: 10 }} />
                  <YAxis allowDecimals={false} tick={{ fontSize: 11 }} />
                  <Tooltip />
                  <Bar dataKey="value" radius={[4, 4, 0, 0]}>
                    {analytics.ticketsByPriority.map((entry) => (
                      <Cell key={entry.name} fill={PRIORITY_COLORS[entry.name] || '#6366f1'} />
                    ))}
                  </Bar>
                </BarChart>
              </ResponsiveContainer>
            </div>
          </div>
        )}

        <div className="p-5 bg-white rounded-xl border border-slate-200 shadow-sm">
          <h3 className="text-sm font-bold text-slate-900 mb-4">Volume Distribution by Status</h3>
          <div className="h-72">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={analytics.ticketsByStatus}>
                <XAxis dataKey="name" tick={{ fontSize: 10 }} />
                <YAxis allowDecimals={false} tick={{ fontSize: 11 }} />
                <Tooltip />
                <Bar dataKey="value" radius={[4, 4, 0, 0]}>
                  {analytics.ticketsByStatus.map((entry) => (
                    <Cell key={entry.name} fill={STATUS_COLORS[entry.name] || '#6366f1'} />
                  ))}
                </Bar>
              </BarChart>
            </ResponsiveContainer>
          </div>
        </div>
      </div>
    </div>
  );
};
