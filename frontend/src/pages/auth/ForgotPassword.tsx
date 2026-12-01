import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import { Mail, Info, ArrowLeft } from 'lucide-react';

export const ForgotPassword: React.FC = () => {
  const [email, setEmail] = useState('');
  const [submitted, setSubmitted] = useState(false);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (email.trim()) {
      setSubmitted(true);
    }
  };

  return (
    <div>
      <div className="mb-6">
        <h3 className="text-xl font-bold text-slate-900">Password Recovery</h3>
        <p className="text-xs text-slate-500 mt-1">
          Submit a password recovery request or view instructions for updating your credentials.
        </p>
      </div>

      {submitted ? (
        <div className="p-4 bg-indigo-50 border border-indigo-200 rounded-xl text-center">
          <Info className="w-8 h-8 text-indigo-600 mx-auto mb-2" />
          <h4 className="text-sm font-semibold text-indigo-900">Administrator Assistance Required</h4>
          <p className="text-xs text-indigo-800 mt-1 leading-relaxed">
            Self-service SMTP email delivery is not enabled in this local environment. Please contact your ResolveX Administrator to reset the account for{' '}
            <span className="font-semibold">{email}</span>, or use <strong>Profile → Change Password</strong> after signing in.
          </p>
          <div className="mt-4">
            <Link
              to="/login"
              className="inline-flex items-center text-xs font-semibold text-indigo-600 hover:text-indigo-800"
            >
              <ArrowLeft className="w-3.5 h-3.5 mr-1" /> Back to Sign In
            </Link>
          </div>
        </div>
      ) : (
        <form onSubmit={handleSubmit} className="space-y-4">
          <div>
            <label className="block text-xs font-semibold text-slate-700 uppercase tracking-wider mb-1">
              Registered Email Address
            </label>
            <div className="relative">
              <Mail className="absolute left-3.5 top-1/2 -translate-y-1/2 w-4 h-4 text-slate-400" />
              <input
                type="email"
                required
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="name@company.com"
                className="w-full pl-10 pr-4 py-2.5 text-sm bg-slate-50 border border-slate-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-500 transition-all"
              />
            </div>
          </div>

          <button
            type="submit"
            className="w-full py-2.5 px-4 border border-transparent rounded-lg shadow-sm text-sm font-semibold text-white bg-indigo-600 hover:bg-indigo-700 focus:outline-none focus:ring-2 focus:ring-offset-2 focus:ring-indigo-500 transition-all"
          >
            Request Password Reset
          </button>

          <div className="text-center pt-2">
            <Link to="/login" className="inline-flex items-center text-xs font-semibold text-slate-600 hover:text-slate-900">
              <ArrowLeft className="w-3.5 h-3.5 mr-1" /> Back to Sign In
            </Link>
          </div>
        </form>
      )}
    </div>
  );
};
