# AGENTS.md — mobile-x（Starlr Android 客户端）

Kotlin + Jetpack Compose（Material 3）论坛客户端，release 直连主站单域名 `https://starlr.tech/`（API 与 app-auth 桥接页同源）。

## 构建环境（本机固定路径）

```bash
export JAVA_HOME=/opt/jdk17
export ANDROID_HOME=/opt/android-sdk
GRADLE=/opt/gradle-8.9/bin/gradle   # 仓库里也有 ./gradlew（8.9）

cd mobile-x && ./gradlew :app:assembleRelease   # 产物 app/build/outputs/apk/release/
./gradlew :app:assembleDebug                    # 本地调试包（连 10.0.2.2:8787）
./gradlew :app:lint                             # 发布前跑一次
```

- 签名：`keystore/starlr-release.jks` + `keystore.properties`（**已提交**，仓库私有；密码别写进文档）。
- 版本：`app/build.gradle.kts` 的 `versionCode`（递增整数）/ `versionName`；当前 v0.1.31 (32)。

## API 约定

- Base URL：`BuildConfig.API_BASE_URL` — release `https://starlr.tech/`（主站单域名，头像等相对路径自动同域），debug `http://10.0.2.2:8787/`（模拟器回环）。运行时可在设置页覆盖（`ServerConfig`，OkHttp 拦截器按当前地址重写请求）。
- 人机验证（2026-11-28 起）：**应用内嵌 Turnstile**——登录页从 `/api/config` 取 `turnstileSiteKey`，点击登录/注册后打开 `TurnstileActivity`：WebView 加载 APK 内置 `assets/turnstile.html`，用 `loadDataWithBaseURL(站点 origin)` 保持文档 origin 与 sitekey 域名一致；token 经 JS 接口（`StarlrBridge.onToken`，失败时自定义 scheme）回传，随后**直接调** `/api/auth/login` 或 `/api/auth/register`（携带 `turnstileToken`）。**不再依赖远端 `/app-auth` 桥接页**——该页曾因站点 CSP（`script-src` 无 `unsafe-inline`）拦截内联脚本而整页失效，导致登录卡在「正在加载…」。
  - 兜底（SSO）：内嵌验证不可用（WebView 被限制 / sitekey 域名未授权 / 网络阻断）时，登录页露出「改用网页登录（SSO）」——Custom Tabs 打开 `app-auth?mode=login|register`，网页完成 Turnstile 后经 `starlr://auth` 深链回传 ticket，`MainActivity` 调 `site-login/redeem` 兑换。
  - 旧流程 `app-login/prepare` + `AuthBridgeActivity` 保留（兼容旧后端/参考），新登录不再使用；`AuthBridgeActivity` 暂不删除。
  - 站点未配置 sitekey（本地 dev / 旧后端）时直接无验证登录；若服务端仍要求验证会返回 `TURNSTILE_FAILED`，App 会补拉配置并提示重试。
  - 密码只存内存（`remember` 而非 `rememberSaveable`），不写入 saved state。
  - Turnstile WebView 要求：JS、DOM storage、第三方 Cookie、会话内 UA 一致（`TurnstileActivity` 已配置，并去掉 `; wv)` 标记）。改 `assets/turnstile.html` / `TurnstilePage` 后需回归登录。

- Bearer 认证：`AuthInterceptor` 注入；401 由 `TokenAuthenticator` 单飞刷新重试；token 存 `TokenStore`（DataStore）。
- 请求模型：`data/ApiModels.kt`。**后端新增字段一律 `@JsonNames` 补充 + 可空默认值**，保持旧 APK 可用。
- 错误转换统一 `toApiError(Throwable)`（区分 DNS/超时/SSL/连接拒绝/HTTP 状态并写 logcat），UI 层只消费 message（中文，来自后端）。

## 目录速览

```
app/src/main/java/com/starlr/app/
  data/        StarlrApi(Retrofit) StarlrRepository AuthInterceptor
               TokenAuthenticator TokenStore Serializers ApiModels
  ui/
    home/ explore/ detail/ compose(发帖) bookmarks notifications/
    profile/ login/ settings/ SessionViewModel.kt
  MainActivity.kt  StarlrApp.kt（导航 + 主题）
  TurnstileActivity.kt / TurnstilePage.kt  应用内 Turnstile（WebView + 内置 assets/turnstile.html）
  ui/components/ImageViewer.kt             全屏图片查看器（缩放/切换/分享/另存为）
  AuthBridgeActivity.kt                    旧 app-auth 桥接页（保留，新登录不再使用）
```

## 界面约定

- 文案全部中文；登录页含用户协议/隐私政策勾选（`legal.tsx` 内容同步）。
- 作者显示名：`authorNickname ?: authorName`（昵称可能为空，勿直接用）。
- 无障碍：所有 IconButton 带 contentDescription；触控目标 ≥ 48dp。
- 主题跟随系统（dark/light 都要检查）；列表用 LazyColumn + key。

## 发布流程

1. `versionCode +1`、`versionName` 按需升级；
2. `./gradlew :app:assembleRelease :app:lint`；
3. APK 复制到仓库 `apk/starlr-x-vX.Y.Z-release.apk`（覆盖旧文件，保持单 APK）；
4. 更新 `README.md` 下载段与版本说明；
5. `gh release create vX.Y.Z apk/starlr-x-vX.Y.Z-release.apk --title … --notes …`（repo：`wwwaaa123122/starlr-forum-android`，私有）；
6. 提交推送（**中文提交信息**，一行主题）。

## 更新检测

- 后端 `GET /api/app/latest`（backend/src/routes/app-update.ts）读 KV `config:app`：
  `{"versionCode":11,"versionName":"0.1.10","hash":"<git短哈希>","notes":"更新说明","url":"下载页地址"}`
- App 每次启动静默检测（接口异常静默跳过）；`versionCode` 大于本地且不等于已跳过版本时弹窗：「更新」打开 url，「跳过此版本」写入 SharedPreferences（`TokenStore.skippedUpdateVersion`）不再提醒该版本。
- 发新版本后更新 KV（改配置无需重新部署）：
  `npx wrangler kv key put "config:app" '<json>' --remote --namespace-id=10623b6e6ae9438299ff5b86a476333c`
- 弹窗标题与说明文字全部来自接口（versionName/notes），应用端不硬编码说明性文案。

## 红线：不得删减既有功能

- **没有得到用户明确许可，不得删减、隐藏或简化任何既有功能**（UI 入口、操作、列表、tab 等都算）。改动时如果发现某功能似乎「多余」或「坏了」，先向用户确认，不得顺手移除。
- 重构/迁移组件时必须保持原功能全集对等（例：Profile 回复行必须有作者昵称与头像；帖子必须有点赞/收藏入口）。每次改动后对照改动前的功能清单自查一遍。

## 已知坑

- Kotlin DSL 里读 properties：文件顶部 `import java.util.Properties`。
- Compose 预览/重组相关 import 容易漏（`remember`、`mutableStateOf`），以 IDE 报错为准逐个补。
- 后端 `/api/posts` 分页参数 `page`（从 1 开始）/`pageSize`；下拉刷新重置 page=1。
- 模拟器连本地后端必须用 10.0.2.2，写 localhost 不通。

## 服务器地址配置（自部署适配）
- API 基址：`app/build.gradle.kts` 的 `buildConfigField("API_BASE_URL", ...)`（debug 指向 10.0.2.2:8787）。
- app-auth 桥接页基址：`buildConfigField("APP_AUTH_BASE_URL", ...)`——浏览器人机验证页部署在 Web Worker 上，与 API 可能不同源；单域名自部署时改成站点根即可。
- 登录桥接页 URL、SSO 源、用户协议/隐私政策链接全部经 `ServerConfig.appAuthUrl()/appSsoOrigin()` 运行时推导，**禁止在代码里新增硬编码域名**。
