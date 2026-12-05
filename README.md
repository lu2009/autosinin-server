<p align="center">
  <img src="web/public/icon-512.png" alt="AutoSinin Icon" width="112" height="112" />
</p>

<h1 align="center">autosinin-server</h1>

<p align="center">
  基于 Kotlin、Ktor 与 SQLite 的 QQ 自动化任务服务，提供账号登录与会话管理、定时任务、QQ 宠物托管以及液态玻璃风格 Web / PWA / 移动端管理台。服务端通过独立签名服务建立 QQ 会话，不依赖 Android 真机或 Xposed 宿主。
</p>

## 功能概览

- **账号与会话**：通过二维码或 Android 登录流程添加账号；管理登录会话、在线状态、设备资料和票据。
- **自动化任务**：按计划运行 QQ 等级相关任务，支持任务开关、账号级任务白名单、手动触发和每日任务账本。
- **QQ 宠物托管**：独立调度宠物巡检、照料和策略任务，可在控制台查看状态、计划及运行记录。
- **Web 管理台与 PWA**：前端位于 `web/`，支持浅/深色主题、PWA 添加到主屏幕，并预留 Capacitor / Tauri 混合 App 远程连接能力；Docker 镜像会自动构建并由 Ktor 服务提供。
- **消息提醒与微信推送**：内置 App 原生本地通知（Capacitor LocalNotifications）与服务端微信/Webhook 推送，原生支持 Server酱（直接填 SendKey）、企业微信群机器人、PushPlus 及 Bark / ntfy。
- **持久化与诊断**：账号、会话数据和任务记录保存在数据目录；提供健康检查、服务日志和运行记录接口。

## 项目结构

| 路径 | 说明 |
| --- | --- |
| `protocol-core/` | 纯 JVM 协议编解码与数据处理模块 |
| `server/` | Ktor 服务、QQ 会话管理、任务引擎、调度器、API 与宠物托管 |
| `qsign-server/` | 内置签名服务 |
| `web/` | React、TypeScript 与 Vite 管理台 |
| `data/` | 本地运行时数据目录；Compose 将其挂载到容器中 |
| `docs/` | 协议和项目说明文档 |

## 快速开始

### Docker Compose（推荐）

仓库根目录提供 `docker-compose.yml`，会构建并启动主服务和内网签名服务。首次启动前准备签名服务所需的本地库文件：

```text
data/qsign/libfekit.so
data/qsign/libQSec.so
```

然后启动：

```bash
cp .env.example .env
docker compose up -d --build
```

主服务默认映射到 `http://localhost:8080`。查看容器状态和日志：

```bash
docker compose ps
docker compose logs -f autosinin-server
```

Compose 将 `./data` 挂载至容器 `/app/data`，数据库、登录会话和签名服务文件会保存在本地数据目录。签名服务仅在 Compose 网络中暴露，不映射到宿主机端口。

### 本地运行

要求 JDK 17 或更新版本，以及 Node.js 22（构建 Web 管理台时需要）。先准备并启动签名服务，再构建前端并运行主服务：

```bash
./gradlew :qsign-server:run
```

另开一个终端：

```bash
cd web
npm ci
npm run build
cd ..
AUTOSININ_SIGN_URL=http://localhost:8081 ./gradlew :server:run
```

服务默认监听 `0.0.0.0:8080`。若只需运行后端，Web UI 未构建时根路径会显示服务状态提示。

## 配置

主服务读取以下环境变量；Compose 场景可在 `.env` 中配置相关项。

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `AUTOSININ_HOST` | `0.0.0.0` | HTTP 监听地址 |
| `AUTOSININ_PORT` | `8080` | HTTP 监听端口 |
| `AUTOSININ_DB_PATH` | `data/autosinin.db` | SQLite 数据库文件路径 |
| `AUTOSININ_SESSION_DIR` | `data/sessions` | QQ 登录会话文件目录 |
| `AUTOSININ_SIGN_URL` | 空 | 签名服务地址；登录和会话恢复需要配置 |
| `AUTOSININ_SIGN_TOKEN` | 空 | 签名服务 Bearer Token（如服务端启用了鉴权） |
| `AUTOSININ_HTTP_PROXY` | 空 | QQ 会话 HTTP 代理 |
| `AUTOSININ_PROTOCOL_MODE` | `android` | 协议模式；Compose 默认 `android` |
| `AUTOSININ_GATEWAY_URL` | 空 | 可选协议网关地址；未设置时使用内置 Stub 作为回退传输 |
| `AUTOSININ_GATEWAY_TOKEN` | 空 | 协议网关 Bearer Token |
| `AUTOSININ_SCHEDULE_ENABLED` | `true` | 是否开启主任务调度 |
| `AUTOSININ_SCHEDULE_START` | `00:00` | 调度在线窗口开始时间，格式 `HH:mm` |
| `AUTOSININ_SCHEDULE_END` | `06:00` | 调度在线窗口结束时间，格式 `HH:mm` |
| `AUTOSININ_DAILY_WINDOW_ENABLED` | `true` | 是否使用每日随机在线窗口；关闭后自动模式不受每日窗口限制 |
| `AUTOSININ_PET_ENABLED` | `true` | 是否开启宠物独立调度器 |
| `AUTOSININ_TASKS` | 内置默认任务 | 全局任务白名单；具体账号白名单优先级更高 |
| `AUTOSININ_API_TOKEN` | 空 | 管理台 `/api/*` 的 Bearer Token 鉴权密钥 |
| `AUTOSININ_SERVERCHAN_KEY` | 空 | 全局 Server酱 SendKey（如 `SCT...` 或 `sctp...`），用于账号掉线/风控与宠物告警推送到微信 |
| `AUTOSININ_NOTIFY_WEBHOOK_URL` | 空 | 全局自定义推送地址（优先级高于 `AUTOSININ_SERVERCHAN_KEY`，自动识别 Server酱 / 企微 / PushPlus / Bark / ntfy） |

签名服务另有 `QSIGN_PORT`、`QSIGN_FEKIT_PATH`、`QSIGN_QSEC_PATH` 配置，默认端口为 `8081`。Compose 中的签名地址默认为 `http://qsign:8081`。

账号在线模式可在控制台按账号调整；每日在线窗口开关只影响自动模式。

## HTTP 接口

打开 `http://localhost:8080` 使用 Web 管理台。常用接口如下：

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| `GET` | `/health` | 健康状态、账号数量及传输类型 |
| `GET` | `/api/tasks` | 查询可用任务目录 |
| `GET` / `POST` | `/api/accounts` | 查询或添加账号 |
| `DELETE` | `/api/accounts/{uin}` | 删除账号 |
| `GET` / `POST` | `/api/accounts/{uin}/tickets` | 查询或更新账号票据 |
| `GET` | `/api/accounts/{uin}/ledger?day=YYYY-MM-DD` | 查看指定日期的任务账本 |
| `GET` | `/api/accounts/{uin}/status` | 查询 QQ 任务状态 |
| `POST` | `/api/accounts/{uin}/run` | 手动运行账号任务 |
| `GET` | `/api/scheduler` | 查看调度器状态 |
| `POST` | `/api/scheduler/config` | 更新调度在线窗口 |
| `POST` | `/api/scheduler/run` | 手动触发全账号调度 |
| `GET` | `/api/runs` | 查询近期任务执行记录，可用 `uin`、`limit` 筛选 |
| `GET` | `/api/logs` | 查询近期服务日志 |
| `GET` | `/api/accounts/{uin}/pet` | 查看账号宠物状态 |
| `GET` / `PUT` | `/api/accounts/{uin}/pet/config` | 查询或更新宠物托管配置 |
| `POST` | `/api/accounts/{uin}/pet/run` | 手动触发一轮宠物巡检 |
| `GET` | `/api/pet/scheduler` | 查看宠物调度器状态 |
| `POST` | `/api/notify/test` | 发送一条微信 / Webhook 测试消息并返回回执 |

账号登录、任务开关、在线模式和宠物操作还有其他接口；完整路由可查看 `server/src/main/routes/`。

## 开发

```bash
# 运行 Kotlin 单元测试
./gradlew test

# 构建管理台
cd web && npm ci && npm run build

# 生成主服务发行包
./gradlew :server:installDist
```

## 移动端（PWA 与原生 App 打包）

### PWA（推荐，零打包成本）

Web 管理台已内置完整的 PWA 清单、多尺寸图标、安全区适配与浅/深色状态栏同步：

- **iOS（Safari）**：打开控制台地址 → 点击底部分享按钮 → 选择「添加到主屏幕」。
- **Android（Chrome / Edge）**：打开控制台地址 → 点击浏览器菜单 → 选择「安装应用」或「添加到主屏幕」。

### 一键打包 Android APK / iOS IPA（Capacitor）

仓库已内置 `web/capacitor.config.ts`（开启 `CapacitorHttp` 绕过跨域 CORS）以及一键出包脚本，脚本会自动安装缺失的 Capacitor 依赖、构建前端、配置局域网 HTTP 放行并输出安装包到 `dist-app/`：

```bash
# macOS / Linux 一键出 Android APK（产物：dist-app/AutoSinin-android-debug.apk）
./scripts/build-android.sh          # 或 ./scripts/build-android.sh release

# Windows PowerShell 一键出 Android APK
.\scripts\build-android.ps1         # 或 .\scripts\build-android.ps1 -Mode release

# macOS 一键出未签名 iOS IPA（产物：dist-app/AutoSinin-ios-unsigned.ipa）
./scripts/build-ios.sh              # 或 ./scripts/build-ios.sh open（打开 Xcode 真机调试）
```

- **首次连接后端**：原生壳（`capacitor:` / `tauri:` / `file:`）首次启动且未配置后端地址时，会自动弹出「连接服务器」窗口（支持 `/health` 连通测试与可选 API Token）；配置完成后可随时点击概览页顶栏的服务器图标修改，也支持通过 `?server=https://...&token=...` 自动写入。
- **原生体验增强**：脚本会自动安装 `@capacitor/app`、`@capacitor/haptics`、`@capacitor/splash-screen`、`@capacitor/local-notifications`，写入正式桌面图标与 Android 13+ `POST_NOTIFICATIONS` 权限；内置 Android 返回键接管、切后台自动暂停轮询、微震动反馈与系统本地通知。
- **GitHub Actions 自动出包**：推送 `v*` 标签或手动触发 `.github/workflows/build-android-apk.yml` 即可在云端自动构建并发布 Android APK。
- **Tauri 2**：如改用 Tauri 2 打包全端，直接指向 `web/dist` 即可，前端会自动识别 `tauri:` 协议并跳过 Service Worker 注册。

## 消息通知与微信推送

系统将通知分为**服务端微信推送**（App 杀后台也能收）与 **App 原生本地通知**（前台/后台活跃期间即时弹窗）：

### 1. 微信消息推送（Server酱 / 企业微信 / PushPlus）

- **全局配置（推荐，覆盖账号掉线 / 需重登 / 宠物告警）**：在 `.env` 或环境变量中配置 `AUTOSININ_SERVERCHAN_KEY=你的SendKey`（支持 Server酱 Turbo `SCT...` 与 Server酱³ `sctp...`），或通过 `AUTOSININ_NOTIFY_WEBHOOK_URL` 填入完整推送地址，重启后端生效。
- **单账号配置**：在宠物页「托管设置 → 数据与报告」中开启「微信 / Webhook 关页通知」，直接填入 Server酱 SendKey 或完整 `.send` 地址；后端会自动识别并适配 **Server酱**、**企业微信群机器人**（`qyapi.weixin.qq.com`）、**PushPlus**（`pushplus.plus`）以及 **Bark / ntfy**。
- **一键验证**：在宠物「诊断」抽屉顶部点击 **测试微信推送**（或调用 `POST /api/notify/test`），即可确认微信通道是否连通。

### 2. App 原生本地通知

- Android / iOS 打包脚本会自动安装 `@capacitor/local-notifications`，并为 Android 13+ 写入 `POST_NOTIFICATIONS` 权限；App 首次连接后端后会自动请求通知权限并创建高优先级告警渠道（`autosinin-alerts`）。
- 账号触发需重新登录、风控受限、意外掉线或宠物产生新告警时，App 会直接弹出系统本地通知；桌面浏览器访问时自动回退到 Web Notification。

## 数据与安全

- `data/` 包含 SQLite 数据库、登录会话及签名服务文件，请按敏感数据保护和备份。
- 管理 API 支持通过环境变量 `AUTOSININ_API_TOKEN` 开启 Bearer Token 鉴权（未配置时默认放行）。公网部署时请务必设置强 Token 并搭配 HTTPS 反向代理。
- `AUTOSININ_GATEWAY_URL` 是可选回退传输配置；未接入实际网关时，协议任务可能无法完成真实请求。
