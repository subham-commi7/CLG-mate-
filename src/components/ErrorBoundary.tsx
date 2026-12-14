import React from 'react';

interface State {
  hasError: boolean;
  message: string;
}

export class ErrorBoundary extends React.Component<{ children: React.ReactNode }, State> {
  constructor(props: { children: React.ReactNode }) {
    super(props);
    this.state = { hasError: false, message: '' };
  }

  static getDerivedStateFromError(error: Error): State {
    return { hasError: true, message: error.message || 'Unexpected error occurred.' };
  }

  render() {
    if (this.state.hasError) {
      return (
        <div className="min-h-screen flex items-center justify-center p-6 bg-[#F6F8FC] text-[#182235]">
          <div className="max-w-md w-full bg-white rounded-2xl p-6 shadow-sm border border-[#E2E7F1]">
            <p className="text-xs font-bold tracking-wider uppercase text-[#DC4458]">
              CLG MATE Recovery Shield
            </p>
            <h1 className="text-xl font-bold mt-1">Something interrupted the screen</h1>
            <p className="text-sm text-[#68758B] mt-2">
              Your local routine, attendance, and notes remain safely stored on this device.
            </p>
            <p className="text-xs font-mono bg-[#EEF2FA] rounded-xl p-3 mt-3 break-words text-[#182235]">
              {this.state.message}
            </p>
            <button
              type="button"
              onClick={() => window.location.reload()}
              className="mt-4 w-full py-3 rounded-xl bg-[#4F46E5] text-white font-semibold text-sm cursor-pointer"
            >
              Reload CLG MATE
            </button>
          </div>
        </div>
      );
    }
    return this.props.children;
  }
}
