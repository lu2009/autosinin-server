# AutoSinin Web UI 与交互设计规范

本文档定义 `web/` 前端控制台的苹果风格（Apple HIG）视觉标准、组件约束与交互原则。后续新增页面或修改交互时，请严格遵循以下约定，避免再次出现多套样式并存、控件重复或动画掉帧问题。

---

## 1. 设计 Token 与主题（唯一来源：`web/src/index.css`）

禁止在组件内硬编码 `slate-*`、`bg-white` 或十六进制色值（除开关圆点等纯白元素外），统一引用 `:root` / `:root[data-theme="dark"]` 语义变量：

| 语义层级 | CSS 变量 | Light | Dark | 用途 |
| --- | --- | --- | --- | --- |
| 应用画布 | `--bg-canvas` | `#F5F5F7` | `#000000` | 主滚动区底色 |
| 分组表面 | `--bg-surface` | `#FFFFFF` | `#1C1C1E` | 卡片与分组列表底色（圆角 `14px`） |
| 弹层表面 | `--bg-elevated` | `#FFFFFF` | `#2C2C2E` | 抽屉、弹窗、下拉菜单底色 |
| 凹陷底色 | `--bg-sunken` | `#EFEFF4` | `#2C2C2E` | 输入框、分段器底槽、数据子格 |
| 静态毛玻璃 | `--bg-vibrancy` | `rgba(249,249,251,.8)` | `rgba(28,28,30,.78)` | 仅用于静态侧边栏与吸顶顶栏 |
| 主/次/弱文字 | `--label-primary` / `secondary` / `tertiary` | `#1D1D1F` / `#6E6E73` / `#8E8E93` | `#F5F5F7` / `#98989D` / `#6E6E73` | 文本层级与图标色（含 `PetGlyph` 表情） |
| 主强调色 | `--tint-blue` | `#007AFF` | `#0A84FF` | 主 CTA、选中态、进度条 |
| 状态色 | `--tint-green` / `orange` / `red` | `#34C759` / `#FF9500` / `#FF3B30` | `#30D158` / `#FF9F0A` / `#FF453A` | 开关/在线、风控/提醒、失败/危险操作 |

---

## 2. 排版与字号底线

- **全局最小字号 `12px`**：禁止出现 `10px` / `11px` 文字。
- **控件字号阶梯**：
  - 辅助说明 / 徽标 / 侧边栏副文案：`12px`
  - 分段控制器（`SegmentedControl`）与次级按钮：`13px`
  - 正文、列表主标题、输入框、原生 `<select>`、下拉菜单选项：`14px`
  - 页面主标题：`18px–19px`（`font-semibold tracking-tight`）
- **等宽数字**：所有计数、比例、金币、倒计时必须加 `tabular-nums`，避免数字刷新抖动。

---

## 3. 基础组件规范（统一使用 `web/src/components/ui/`）

禁止在业务页面中手写重复的按钮、开关、分组容器或弹窗遮罩：

- `Button`：支持 `primary` / `secondary` / `ghost` / `danger` 与 `sm` / `md` / `icon`。每个视图顶部工具栏**最多只放 1 个 `primary` 实心蓝按钮**。
- `Switch`：苹果系统绿开关（`--tint-green`），用于即时生效的布尔开关。
- `SegmentedControl`：用于同级视图或互斥模式切换，**禁止连续纵向堆叠超过 2 层分段器**。
- `GroupedList`：iOS 设置风格分组容器，行间用 `divide-y divide-[var(--line-subtle)]`。
- `Badge`：状态徽标，优先使用 `dot` 圆点指示在线/离线/完成/异常。
- `DropdownMenu`：通过 `createPortal(..., document.body)` 渲染，按触发按钮视口坐标定位，用于收纳低频操作与危险操作（如删除账号、切换在线模式）。
- `Sheet`：统一侧滑抽屉（`drawer`）与居中模态框（`modal`）。
- `CommandPalette`：全局 `⌘K` / `Ctrl+K` 快速切换面板。

---

## 4. 弹层层级（`z-index`）与流畅动画红线

为确保 60/120fps 丝滑体验且不破坏原生 `<select>` 定位，必须遵守以下三条红线：

1. **禁止在遮罩层与动画抽屉上使用 `backdrop-filter: blur(...)`**：毛玻璃（`.ui-vibrancy`）仅允许用于静态侧边栏与吸顶顶栏；弹层统一采用纯色 `--bg-elevated` + 阴影 `--shadow-sheet`。
2. **禁止在抽屉或弹窗容器上常驻 `contain: layout` 或 `will-change: transform`**：否则会导致 Chromium/Safari 下内部原生 `<select>` 弹出层坐标偏移；动画仅使用轻量 `translate3d` + `opacity` 关键帧（`140ms–190ms`）。
3. **打开抽屉时暂停高频定时器**：如 `PetPanel` 打开抽屉时暂停 1 秒倒计时 `setInterval`，避免表单每秒整树重渲染。

统一 `z-index` 层级顺序：
- 吸顶顶栏 / 侧边栏：`z-10` / `z-20`
- 主抽屉 / 模态框（`Sheet`、`PetSheet`、`CommandPalette`）：`z-50`
- 二级子抽屉（`FriendCacheSheet`）：`z-[60]`
- 浮层菜单（`DropdownMenu`）：`z-[70]`
- 二次确认框（`ConfirmDialog`）：`z-[75]`
- 全局通知（`ToastContainer`）：`z-[80]`

---

## 5. 信息架构与响应式断点

- **统一响应式断点 `md (768px)`**：移动端侧边栏抽屉、汉堡按钮与遮罩全部以 `md:` 切换，禁止混用自定义像素断点与 `lg:`。
- **一件事只有一个入口**：同一操作（如运行全部、在线模式切换、打开设置/排班）不在同一页面重复放置。
- **宠物模块三段式结构**：
  1. 顶部一体化状态主卡（左：实时状态环与倒计时；右：总开关、巡检按钮与数值进度条）。
  2. 中部等高对称双栏（左：托管方式 + 2 个一体化抽屉入口；右：今日战绩与昨日对比）。
  3. 底部可折叠今日动态（默认展示 8 条，可展开全部）。
  4. 所有宠物弹窗收口为 2 个内置多标签切换的 Inspector 抽屉：**火花与诊断**（`火花补踩` / `诊断与 PK`）与**高级设置与排班**（`托管设置` / `排班编排` / `暂停与关于`）。
