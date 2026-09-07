# 便签 APK

极简 Google Keep 风格便签，WebView 壳 + 原生云同步桥接，零第三方 SDK。

## 项目结构
```
app/src/main/assets/notes.html        前端主体（UI、AI调用逻辑）
app/src/main/java/.../MainActivity.kt WebView容器
app/src/main/java/.../JsBridge.kt     JS <-> Kotlin 桥接（本地存储/云同步/AI配置）
app/src/main/java/.../CloudSync.kt    Google Drive appData / OneDrive approot 的 OAuth+REST 实现
.github/workflows/build.yml           push到main后自动在GitHub Actions编译debug APK
```

## 上传到你自己的仓库

```bash
cd notes-apk
git init
git add .
git commit -m "init"
git remote add origin https://github.com/lowkeyelves/<你的仓库名>.git
git push -u origin main
```

推送后去仓库的 Actions 标签页，等 "Build APK" 跑完，在这次运行的 Artifacts
里下载 `notes-debug-apk`，里面是 `app-debug.apk`，直接装手机上就能用。
（debug包默认签名，仅供自己安装测试；要发布正式版还需要单独配置签名，需要的话我可以补一版发布签名的workflow。）

## 云同步：需要你自己去注册两个 OAuth 应用

这一步没法帮你代劳——client id 是跟你的开发者账号绑定的。

### Google Drive
1. 打开 [Google Cloud Console](https://console.cloud.google.com/) → 新建项目
2. 启用 "Google Drive API"
3. "OAuth 同意屏幕" 选外部/测试模式即可（个人用不需要过审）
4. "凭据" → 创建 OAuth 客户端 → 类型选 **"桌面应用" (Desktop app)**
   （用桌面应用类型是因为要走自定义 scheme 重定向做PKCE，Android类型反而不方便）
5. 拿到 Client ID 和 Client Secret，填进
   `app/src/main/res/values/strings.xml` 的 `google_client_id` / `google_client_secret`
6. 不需要额外配置重定向URI白名单——桌面应用类型默认放行任意 `redirect_uri`

### OneDrive (Microsoft)
1. 打开 [Azure Portal](https://portal.azure.com/) → Azure Active Directory → App registrations → 新建
2. 支持的账户类型选 "任意组织目录和个人Microsoft账户"
3. 添加平台 → 选 **"Mobile and desktop applications"**，重定向 URI 填
   `notes-oauth://callback`
4. API权限 → 添加 Microsoft Graph 委托权限 `Files.ReadWrite.AppFolder`、`offline_access`
5. 拿到应用程序(客户端) ID，填进 `strings.xml` 的 `ms_client_id`
   （这个走公共客户端PKCE流程，不需要client secret）

改完 strings.xml 后 commit + push，Actions 会重新编译。

## AI API 兼容性

设置面板里选提供商：
- **Anthropic**：不填Key时走应用内置代理（免费）；填了Key/地址就走标准 Anthropic Messages API 格式
- **OpenAI 兼容**：适配所有 `/v1/chat/completions` 协议的服务——OpenAI 官方、DeepSeek、Moonshot(Kimi)、
  你自己的 Cloudflare Worker 网关等，填对应的接口地址、模型名、Key即可

## 已知限制 / TODO
- 云同步是"整份覆盖"式备份，不是逐条合并的双向同步——多设备同时改容易互相覆盖
- token 明文存 SharedPreferences，没做加密存储
- 没做 access_token 过期自动刷新，过期后要在设置里重新点"连接"
- debug包默认签名，正式分发建议加签名流程（可以再要一版）
