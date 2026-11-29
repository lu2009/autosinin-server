import { useState } from 'react';
import { qqAvatarUrl } from '../api';

interface QqAvatarProps {
  uin: string;
  nickname?: string;
  size?: number;
  className?: string;
  style?: React.CSSProperties;
}

export function QqAvatar({ uin, nickname, size = 36, className = '', style }: QqAvatarProps) {
  const [failed, setFailed] = useState(false);
  const label = (nickname && nickname !== uin ? nickname : uin).trim();
  const initial = label ? Array.from(label)[0] : '?';
  const box: React.CSSProperties = {
    width: size,
    height: size,
    backgroundColor: 'var(--apple-surface-secondary)',
    ...style,
  };

  if (failed) {
    return (
      <span
        className={`flex shrink-0 items-center justify-center rounded-full font-semibold text-white ${className}`}
        style={{ ...box, fontSize: Math.round(size * 0.42) }}
      >
        {initial}
      </span>
    );
  }

  return (
    <img
      src={qqAvatarUrl(uin)}
      alt={label}
      width={size}
      height={size}
      loading="lazy"
      referrerPolicy="no-referrer"
      onError={() => setFailed(true)}
      className={`shrink-0 rounded-full object-cover ${className}`}
      style={box}
    />
  );
}
