import { useEffect, useState } from 'react';
import { Coins, Droplets, RefreshCw, Smile, Sparkles, Zap } from 'lucide-react';
import type { PetOverviewDto } from '../../api';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Switch } from '../ui/Switch';
import { C, countdown, metric } from './petUtils';
import { PetGlyph, Ring } from './PetPrimitives';
import type { PetLookModel } from './petViewModels';

function LiveCountdown({ targetMs, tint }: { targetMs: number; tint: string }) {
  const [tick, setTick] = useState(() => Date.now());
  useEffect(() => {
    const t = window.setInterval(() => setTick(Date.now()), 1000);
    return () => window.clearInterval(t);
  }, []);
  const remain = Math.max(0, targetMs - tick);
  if (remain <= 0) return null;
  return (
    <div
      className="tabular-nums mt-2 text-[26px] font-semibold leading-none tracking-tight"
      style={{ color: tint }}
    >
      {countdown(remain)}
    </div>
  );
}

interface PetStatusCardProps {
  pet: PetOverviewDto;
  name: string;
  look: PetLookModel;
  applyPending: boolean;
  runPending: boolean;
  recallPending: boolean;
  onToggleEnabled: (enabled: boolean) => void;
  onRun: () => void;
  onRecall: () => void;
}

export function PetStatusCard({
  pet,
  name,
  look,
  applyPending,
  runPending,
  recallPending,
  onToggleEnabled,
  onRun,
  onRecall,
}: PetStatusCardProps) {
  const cfg = pet.config;
  const pending = pet.pending;
  const hasSnapshot = pet.petId !== '';

  const vitals = [
    { key: 'hunger', label: '体力', value: pet.hunger, tint: C.work, Icon: Zap },
    { key: 'clean', label: '清洁', value: pet.clean, tint: C.adventure, Icon: Droplets },
    { key: 'feel', label: '心情', value: pet.feel, tint: C.care, Icon: Smile },
  ] as const;

  return (
    <section
      className="ui-hero relative overflow-hidden p-5 sm:p-6"
      style={{
        backgroundImage: `radial-gradient(circle at 12% 24%, color-mix(in srgb, ${look.tint} 11%, transparent) 0%, transparent 54%)`,
      }}
    >
      <div className="grid items-center gap-6 md:grid-cols-12">
        <div className="flex flex-col items-center gap-5 sm:flex-row sm:items-center md:col-span-7">
          <div className="relative flex h-[136px] w-[136px] shrink-0 items-center justify-center">
            <div
              className="pet-glow absolute h-[144px] w-[144px] rounded-full"
              style={{
                background: `radial-gradient(circle, color-mix(in srgb, ${look.tint} 18%, transparent) 0%, transparent 70%)`,
              }}
            />
            {(look.showRing || look.progress !== null) && (
              <Ring progress={look.progress} tint={look.tint} size={136} />
            )}
            <PetGlyph mood={look.mood} tint={look.tint} size={86} />
          </div>

          <div className="min-w-0 flex-1 text-center sm:text-left">
            <div className="flex flex-wrap items-center justify-center gap-2 sm:justify-start">
              <span className="text-[13px] font-medium text-[var(--label-secondary)]">
                {name}
              </span>
              <Badge tone={cfg.enabled && pet.online ? 'success' : 'neutral'} dot>
                {!cfg.enabled ? '已暂停' : pet.online ? '托管中' : '等待上线'}
              </Badge>
            </div>
            <h2 className="mt-1 text-[22px] font-semibold tracking-tight text-[var(--label-primary)]">
              {look.title}
            </h2>
            <p className="mt-0.5 text-[13px] text-[var(--label-secondary)]">{look.subtitle}</p>
            {look.narrative ? (
              <p className="mt-1 truncate text-[12px] italic" style={{ color: look.tint }}>
                “{look.narrative}”
              </p>
            ) : look.narrativePlaceholder ? (
              <p className="mt-1 text-[12px] text-[var(--label-tertiary)]">
                {look.narrativePlaceholder}
              </p>
            ) : null}
            {look.countdownTargetMs && (
              <LiveCountdown targetMs={look.countdownTargetMs} tint={look.tint} />
            )}
            {pending && pending.kind !== 'pk' && pet.online && (
              <div className="mt-2.5 flex justify-center sm:justify-start">
                <Button
                  variant="secondary"
                  size="sm"
                  loading={recallPending}
                  onClick={onRecall}
                >
                  立即召回
                </Button>
              </div>
            )}
          </div>
        </div>

        <div className="space-y-3.5 border-t border-[var(--line-subtle)] pt-5 md:col-span-5 md:border-t-0 md:border-l md:pt-0 md:pl-6">
          <div className="flex items-center justify-between gap-2">
            <Switch
              checked={cfg.enabled}
              disabled={applyPending}
              onChange={onToggleEnabled}
              label={cfg.enabled ? '托管中' : '开启托管'}
            />
            <Button
              variant="secondary"
              size="sm"
              loading={runPending}
              icon={<RefreshCw className="h-3.5 w-3.5" />}
              onClick={onRun}
            >
              巡检
            </Button>
          </div>

          <div className="space-y-2.5">
            {vitals.map(({ key, label, value, tint, Icon }) => (
              <div key={key} className="flex items-center gap-2.5">
                <Icon className="h-3.5 w-3.5 shrink-0" style={{ color: tint }} />
                <span className="w-8 shrink-0 text-[12px] text-[var(--label-secondary)]">
                  {label}
                </span>
                <div className="h-1.5 flex-1 overflow-hidden rounded-full bg-[var(--bg-sunken)]">
                  <div
                    className="h-full rounded-full transition-all duration-300"
                    style={{
                      width: `${hasSnapshot ? Math.max(0, Math.min(100, value)) : 0}%`,
                      backgroundColor: tint,
                    }}
                  />
                </div>
                <span className="tabular-nums w-8 text-right text-[12px] font-medium text-[var(--label-primary)]">
                  {hasSnapshot ? metric(value) : '—'}
                </span>
              </div>
            ))}
          </div>

          <div className="flex items-center justify-between border-t border-[var(--line-subtle)] pt-2.5 text-[12px] text-[var(--label-secondary)]">
            <span className="tabular-nums inline-flex items-center gap-1.5 font-medium text-[var(--label-primary)]">
              <Coins className="h-3.5 w-3.5 text-[var(--tint-orange)]" />
              金币 {hasSnapshot ? metric(pet.gold) : '—'}
            </span>
            <span className="tabular-nums inline-flex items-center gap-1.5 font-medium text-[var(--label-primary)]">
              <Sparkles className="h-3.5 w-3.5 text-[var(--tint-blue)]" />
              综合 {hasSnapshot ? metric(pet.total) : '—'}
            </span>
          </div>
        </div>
      </div>
    </section>
  );
}
