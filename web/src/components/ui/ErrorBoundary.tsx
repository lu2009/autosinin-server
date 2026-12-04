import { Component, type ErrorInfo, type ReactNode } from 'react';
import { AlertTriangle, RefreshCw } from 'lucide-react';
import { Button } from './Button';

interface ErrorBoundaryProps {
  children: ReactNode;
  resetKey?: string | number | null;
  title?: string;
  compact?: boolean;
  onReset?: () => void;
}

interface ErrorBoundaryState {
  error: Error | null;
}

function isChunkLoadError(err: Error | null): boolean {
  if (!err) return false;
  return /ChunkLoadError|Loading chunk|Failed to fetch dynamically imported module|Importing a module script failed/i.test(
    `${err.name} ${err.message}`,
  );
}

export class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
  state: ErrorBoundaryState = { error: null };

  static getDerivedStateFromError(error: Error): ErrorBoundaryState {
    return { error };
  }

  componentDidCatch(_error: Error, _info: ErrorInfo) {
    // Error is captured in state and displayed in fallback UI
  }

  componentDidUpdate(prevProps: ErrorBoundaryProps) {
    if (this.state.error && prevProps.resetKey !== this.props.resetKey) {
      this.setState({ error: null });
    }
  }

  handleRetry = () => {
    this.setState({ error: null });
    this.props.onReset?.();
  };

  render() {
    const { error } = this.state;
    if (!error) return this.props.children;

    const chunkErr = isChunkLoadError(error);
    const title = this.props.title ?? (chunkErr ? '页面资源已更新' : '面板加载出错');
    const detail = chunkErr
      ? '前端已重新构建，刷新页面即可加载最新模块。'
      : error.message || '发生了未预期的渲染异常';

    return (
      <div
        className={`flex flex-1 flex-col items-center justify-center px-6 text-center ${
          this.props.compact ? 'py-12' : 'min-h-[60vh] py-16'
        }`}
      >
        <div className="mb-3 grid h-11 w-11 place-items-center rounded-2xl bg-[var(--tint-orange-soft)] text-[var(--tint-orange-text)]">
          <AlertTriangle className="h-5 w-5" />
        </div>
        <h3 className="text-[15px] font-semibold text-[var(--label-primary)]">{title}</h3>
        <p className="mt-1 max-w-xs break-words text-[12px] text-[var(--label-secondary)]">
          {detail}
        </p>
        <div className="mt-4 flex items-center gap-2">
          <Button
            variant="secondary"
            size="sm"
            icon={<RefreshCw className="h-3.5 w-3.5" />}
            onClick={this.handleRetry}
          >
            重试
          </Button>
          <Button variant="primary" size="sm" onClick={() => window.location.reload()}>
            刷新页面
          </Button>
        </div>
      </div>
    );
  }
}
