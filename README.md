# BiliTV（bilibili-tv）

自研的哔哩哔哩 TV 版客户端（Android TV / 大屏），包名 `com.csy.bilitv`。
不修改、不重签名官方 APK，而是基于 B 站公开 Web API 独立实现：原生 Java +
AndroidX + Media3(ExoPlayer)，面向遥控器（D-pad）操作，支持在 redroid 容器
与真机上运行。

## 功能列表

- **四个频道 Tab**：推荐（首页信息流）/ 热门 / 搜索 / 我的（缓存与设置），
  Tab 获焦即切换，各 Tab 数据独立缓存，切回不重复请求。
- **视频浏览**：4 列网格卡片（封面 + 标题 + UP 主 + 时长），Glide 加载，
  分页加载，D-pad 方向键导航。
- **播放**：view 接口取 cid → playurl 取 durl → ExoPlayer 播放 MP4；
  OK 播放/暂停，左右键 ±10s，播放结束按 OK 从头再播。
- **清晰度**：360P / 480P / 720P（qn=16/32/64），设置持久化。
- **停滞自愈**：每秒检测播放头推进；连续 12s 停滞或 BUFFERING 超 15s 时，
  优先切 durl 备用地址，无备用则重新拉取 playurl 换 CDN 边缘节点（最多 2 次），
  仍失败则提示错误并支持重试。
- **音频焦点与后台行为**：前台持有 `AUDIOFOCUS_GAIN` 焦点；被其他应用抢占时
  自动暂停、焦点归还后恢复（仅当失去前处于播放态）；按 HOME/锁屏进后台即暂停
  并释放焦点，回前台不自动续播；退出页面释放播放器与焦点。
- **错误兜底**：网络失败、HTTP 非 2xx、code!=0、解析异常、回调内未捕获的
  RuntimeException 一律转为中文错误提示，不崩溃。
- **搜索风控**：搜索接口自动携带持久化的 `buvid3` Cookie，规避 412 风控。

## 目录结构

```
bilibili-tv/
├── build.gradle                  # 根构建脚本（AGP 8.5.2）
├── settings.gradle
├── gradle.properties
├── gradlew / gradle/wrapper      # Gradle wrapper（本机亦可用系统 Gradle 8.9）
└── app/
    ├── build.gradle              # compileSdk 34 / minSdk 24 / targetSdk 34
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml   # TV banner + LEANBACK_LAUNCHER 入口
        ├── java/com/csy/bilitv/
        │   ├── MainActivity.java       # 主页：Tab + 网格 + 搜索 + 设置
        │   ├── PlayerActivity.java     # 播放页：ExoPlayer + 音频焦点 + 停滞自愈
        │   ├── BiliClient.java         # B 站公开 API 客户端（OkHttp + Gson）
        │   ├── Models.java             # API 响应模型（Envelope/View/Playurl/...）
        │   ├── Prefs.java              # SharedPreferences：清晰度、buvid3
        │   ├── VideoGridAdapter.java   # RecyclerView 网格适配器
        │   ├── RatioImageView.java     # 固定比例封面视图
        │   └── KeywordEditText.java    # 搜索输入框
        └── res/                    # layout / values / drawable / mipmap
```

## 构建环境与命令

| 项 | 版本 |
|---|---|
| JDK | 17 |
| Android Gradle Plugin | 8.5.2 |
| Gradle | 8.9 |
| compileSdk / targetSdk | 34 |
| minSdk | 24 |

```bash
# 构建环境（JDK17 + Android SDK + Gradle 8.9）
source ~/tools/android-env.sh

# 构建 debug APK
gradle assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

## 安装到 redroid 容器

```bash
# 查看容器（示例：127.0.0.1:5555 为 Android 11 redroid）
adb devices

# 安装（-r 覆盖升级）
adb -s 127.0.0.1:5555 install -r app/build/outputs/apk/debug/app-debug.apk

# 启动
adb -s 127.0.0.1:5555 shell am start -n com.csy.bilitv/.MainActivity

# 回归观察
adb -s 127.0.0.1:5555 logcat -b crash -d | grep bilitv   # 应为空
```

D-pad 模拟：`adb shell input keyevent KEYCODE_DPAD_UP/DOWN/LEFT/RIGHT`、
`KEYCODE_DPAD_CENTER`（等同 OK）、`KEYCODE_BACK`、`KEYCODE_HOME`。

## API 说明

全部走 `https://api.bilibili.com` 公开接口，匿名链路（无登录态）：

| 接口 | 用途 | 关键点 |
|---|---|---|
| `/x/web-interface/index/top/feed/rcmd` | 推荐流 | `fresh_idx` 递增翻页 |
| `/x/web-interface/popular` | 热门 | `pn` 从 1 起分页 |
| `/x/web-interface/search/type` | 搜索 | 需 `buvid3` Cookie，否则 412 |
| `/x/web-interface/view` | 视频详情 | `cid` 取 `data.cid`，缺失取 `data.pages[0].cid` |
| `/x/player/playurl` | 播放地址 | `platform=html5&fnval=1`，匿名仅 durl（MP4 混流） |

请求约定：

- **UA 必填**：播放 CDN 地址无 Chrome UA 会 403，所有请求统一携带桌面 Chrome UA；
- **Referer**：统一携带 `https://www.bilibili.com/`，ExoPlayer 的
  HttpDataSource 同样注入 UA/Referer；
- 响应统一为 `{code, message, data}` Envelope，`code!=0` 视为失败并提示中文原因。

## 已验证环境

- redroid 容器：Android 11（x86_64）、Android 13、Android 14 均安装、启动、
  浏览、播放通过；
- 播放链路（推荐/热门/搜索进详情页 → 起播 → 进度推进 → HOME 后台暂停 →
  回前台恢复 → BACK 退出不崩溃）在 redroid Android 11 上回归通过；
- `logcat -b crash` 无本应用崩溃记录。

## 已知限制

- **匿名链路仅 720P**：未登录时 playurl 只返回 durl（MP4 混流，最高 720P），
  无 1080P/4K、无 DASH 多编码；
- **无登录态**：不支持扫码登录，因此无收藏、历史同步、大会员内容；
- **无弹幕**：仅播放视频流本身；
- **部分视频软解卡顿**：redroid 无硬件解码，个别高码率/特殊编码视频在容器内
  播放头推进缓慢（已有停滞自愈缓解，真机硬解不受影响）；
- 搜索接口依赖 `buvid3` 风控 Cookie，极端情况下仍可能触发 412。

## Roadmap

- [ ] 扫码登录（接入 QR 登录接口，解锁 1080P+ / DASH / 收藏历史）
- [ ] 弹幕获取与渲染（ASS/XML 弹幕，可开关）
- [ ] 播放页选集/分 P 切换（多 `pages` 视频）
- [ ] 收藏与历史同步（登录态下）
- [ ] 首页卡片长按快捷菜单（稍后再看等）
- [ ] 真机 Android TV 遥控器焦点动效打磨与 10-foot UI 适配

## 免责说明

本项目仅供技术学习与研究，通过公开接口获取内容；B 站相关商标与内容版权归
哔哩哔哩所有。