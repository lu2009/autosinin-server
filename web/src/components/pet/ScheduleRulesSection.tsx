import { ArrowDown, ArrowUp, Plus, Trash2 } from 'lucide-react';
import type { PetScheduleRuleDto } from '../../api';
import { C } from './petUtils';

interface ScheduleRulesSectionProps {
  rules: PetScheduleRuleDto[];
  onAddRule: () => void;
  onUpdateRule: (idx: number, patch: Partial<PetScheduleRuleDto>) => void;
  onMoveRule: (idx: number, delta: -1 | 1) => void;
  onRemoveRule: (idx: number) => void;
}

export function ScheduleRulesSection({
  rules,
  onAddRule,
  onUpdateRule,
  onMoveRule,
  onRemoveRule,
}: ScheduleRulesSectionProps) {
  return (
    <section>
      <div className="flex items-center justify-between pb-2">
        <div className="ui-section-label px-1">
          例外规则{rules.length > 0 ? ` · ${rules.length}/20` : ''}
        </div>
        <button
          type="button"
          disabled={rules.length >= 20}
          className="inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[12px] font-medium disabled:opacity-40"
          style={{ background: `color-mix(in srgb, ${C.accent} 12%, transparent)`, color: C.accent }}
          onClick={onAddRule}
        >
          <Plus className="h-3.5 w-3.5" />
          添加规则
        </button>
      </div>

      <div
        className="rounded-[16px] px-3.5 py-2"
        style={{ background: C.surface, border: `1px solid ${C.line}` }}
      >
        {rules.length === 0 ? (
          <div className="py-2 text-[12px]" style={{ color: C.muted }}>
            未配置规则时，当前步骤做不了会默认跳到下一步。
          </div>
        ) : (
          <div className="divide-y" style={{ borderColor: C.line }}>
            {rules.map((r, idx) => {
              const numeric = ['gold_below', 'stamina_below', 'clean_below'].includes(r.cond);
              return (
                <div key={r.id || idx} className="flex flex-wrap items-center gap-1.5 py-2.5 text-[12px]">
                  <span style={{ color: C.muted }}>当</span>
                  <select
                    aria-label="触发条件"
                    className="ui-input !w-auto !py-1 text-[12px]"
                    value={r.cond}
                    onChange={(e) => {
                      const cond = e.target.value;
                      onUpdateRule(idx, {
                        cond,
                        value:
                          cond === 'gold_below'
                            ? 500
                            : ['stamina_below', 'clean_below'].includes(cond)
                              ? 30
                              : 0,
                      });
                    }}
                  >
                    <option value="gold_below">金币低于</option>
                    <option value="stamina_below">体力低于</option>
                    <option value="clean_below">清洁低于</option>
                    <option value="study_fee_unaffordable">学费不够</option>
                    <option value="step_unavailable">这步做不了</option>
                    <option value="pay_tired">今日已判疲劳</option>
                  </select>

                  {numeric && (
                    <input
                      type="number"
                      className="ui-input tabular-nums !w-[74px] !py-1 text-center text-[12px]"
                      min={0}
                      max={r.cond === 'gold_below' ? 100000 : 100}
                      value={r.value}
                      onChange={(e) => onUpdateRule(idx, { value: Number(e.target.value) })}
                    />
                  )}

                  <span style={{ color: C.muted }}>→</span>

                  <select
                    aria-label="执行动作"
                    className="ui-input !w-auto !py-1 text-[12px]"
                    value={r.then}
                    onChange={(e) => onUpdateRule(idx, { then: e.target.value })}
                  >
                    <option value="skip_step">跳过这步</option>
                    <option value="pause">停下来</option>
                    <option value="work">去打工</option>
                    <option value="study">去学习</option>
                    <option value="adventure">去冒险</option>
                    <option value="care">先照顾</option>
                  </select>

                  <div className="ml-auto flex items-center gap-1">
                    <button
                      type="button"
                      aria-label="规则上移"
                      disabled={idx === 0}
                      className="rounded p-1 disabled:opacity-30"
                      style={{ color: C.muted }}
                      onClick={() => onMoveRule(idx, -1)}
                    >
                      <ArrowUp className="h-3.5 w-3.5" />
                    </button>
                    <button
                      type="button"
                      aria-label="规则下移"
                      disabled={idx === rules.length - 1}
                      className="rounded p-1 disabled:opacity-30"
                      style={{ color: C.muted }}
                      onClick={() => onMoveRule(idx, 1)}
                    >
                      <ArrowDown className="h-3.5 w-3.5" />
                    </button>
                    <button
                      type="button"
                      aria-label="删除规则"
                      className="rounded p-1"
                      style={{ color: C.danger }}
                      onClick={() => onRemoveRule(idx)}
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
      <div className="mt-1.5 px-1 text-[12px]" style={{ color: C.muted }}>
        规则从上往下匹配，第一条命中的生效。喂食洗澡永远优先，不用写进排班。
      </div>
    </section>
  );
}
