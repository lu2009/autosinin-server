import { useState } from 'react';
import type { PetConfigDto } from '../../api';
import { C } from './petUtils';
import { SettingNumberRow, SettingSwitchRow, SettingTimeRow } from './SettingsControls';

interface SparkSettingsCardProps {
  config: PetConfigDto;
  onUpdateConfig: (patch: Partial<PetConfigDto>) => void;
}

export function SparkSettingsCard({ config, onUpdateConfig }: SparkSettingsCardProps) {
  const [showSettings, setShowSettings] = useState(false);

  return (
    <div
      className="mt-3 rounded-[20px] px-4 py-3"
      style={{ background: C.surface, border: `1px solid ${C.line}` }}
    >
      <button
        type="button"
        onClick={() => setShowSettings((v) => !v)}
        className="flex w-full items-center justify-between text-left"
      >
        <div>
          <div className="text-[13px] font-medium">火花设置</div>
          <div className="mt-0.5 text-[12px]" style={{ color: C.muted }}>
            {config.sparkEnabled
              ? `每天自动踩 · 每轮 ${config.sparkPerRound} 人 · ${config.sparkMaxPerDay > 0 ? `每天 ${config.sparkMaxPerDay} 人` : '不限日上限'}`
              : '自动踩火花已关闭（仅手动补踩）'}
          </div>
        </div>
        <span className="text-[12px] font-medium" style={{ color: C.accent }}>
          {showSettings ? '收起' : '展开'}
        </span>
      </button>
      {showSettings && (
        <div className="mt-3 space-y-1 border-t pt-2" style={{ borderColor: C.line }}>
          <SettingSwitchRow
            label="每天自动踩好友"
            onHint="每天踩所有 QQ 宠物好友各一次，火花名单里排除的人除外（白名单模式只踩名单里的人）。"
            offHint="不自动踩好友。"
            checked={config.sparkEnabled}
            onChange={(v) => onUpdateConfig({ sparkEnabled: v })}
          />
          {config.sparkEnabled && (
            <>
              <SettingSwitchRow
                label="回踩访客"
                onHint="非好友访客踩了你，就自动回踩一次，每人每天一次，火花名单排除的人不算。"
                offHint="不回踩非好友访客。"
                checked={config.sparkReturnEnabled}
                onChange={(v) => onUpdateConfig({ sparkReturnEnabled: v })}
              />
              <SettingNumberRow
                label="每轮最多踩几人"
                value={config.sparkPerRound}
                min={1}
                max={50}
                unit="人"
                presets={[3, 5, 10]}
                onChange={(v) => onUpdateConfig({ sparkPerRound: v })}
              />
              <SettingNumberRow
                label="每天最多踩"
                value={config.sparkMaxPerDay}
                min={0}
                max={500}
                unit="人"
                unlimitedValue={0}
                presets={[20, 50, 100]}
                onChange={(v) => onUpdateConfig({ sparkMaxPerDay: v })}
              />
              <SettingSwitchRow
                label="断火风险提醒"
                onHint="连续 5 天以上未互踩时发出站内/系统提醒。"
                offHint="关闭断火提醒。"
                checked={config.sparkRemindOn}
                onChange={(v) => onUpdateConfig({ sparkRemindOn: v })}
              />
              <SettingSwitchRow
                label="晚间未互踩提醒"
                onHint="到了晚间提醒时间若仍有未互踩好友则推送提醒。"
                offHint="不发晚间未互踩提醒。"
                checked={config.sparkTonightOn}
                onChange={(v) => onUpdateConfig({ sparkTonightOn: v })}
              />
              {config.sparkTonightOn && (
                <SettingTimeRow
                  label="晚间提醒时间"
                  minutes={config.sparkTonightAtMin ?? 1260}
                  onChange={(v) => onUpdateConfig({ sparkTonightAtMin: v })}
                />
              )}
            </>
          )}
        </div>
      )}
    </div>
  );
}
