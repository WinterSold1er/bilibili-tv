# BiliTV（bilibili-tv）

自研的哔哩哔哩 TV 版客户端（Android TV / 大屏），包名 `com.csy.bilitv`。
不修改、不重签名官方 APK，而是基于 B 站公开 Web API 独立实现：原生 Java +
AndroidX + Media3(ExoPlayer)，面向遥控器（D-pad）操作，支持在 redroid 容器
与真机上运行。

## 版本变更

> 当前为 **0.x 测试版**（0.10.0-beta / versionCode 10010）。以下历史条目均为
> 内部测试构建（非正式发布），统一改用 0.x beta 命名。

### 0.2.2-beta（versionCode 10002，内部测试构建）

- **TV 分辨率适配**：UI 锁定 1280x720@240dpi 设计画布（`ScaledLayout` 等比缩放
  居中 + `UiScale` 固定 densityDpi=240），1920x1080 电视 1.5x 精确铺满、
  1280x720 设备零变化；遥控焦点/按键导航不受缩放影响。
- **播放页**：PlayerView 改用 TextureView（surface_type=texture_view），
  画面跟随画布缩放，避免 SurfaceView 独立图层在缩放下错位黑屏。
- **布局修正**：首页网格右 padding、评论面板宽度改按设计画布宽（1280px）
  计算，不再依赖物理屏宽。

### 0.2.1-beta（versionCode 10001，内部测试构建）

- **弹幕重做**：直播飞行弹幕（直播间弹幕实时飞越画面）。
- **VOD 增强**：VOD 多轨飞行弹幕（按时间轴对齐的滚动弹幕）。
- **弹幕设置面板**：遥控 MENU 打开，6 项设置（开关/字号/透明度/速度/显示区域/顶部遮挡等）。
- **弹幕颜色判定修复**：白/彩色弹幕判定修复。

### 0.2.0-beta（versionCode 10000，内部测试构建）

- 首个内部测试构建：品牌全面替换为 BiliTV + release 签名配置（仅构建方式，非正式发布）。

## 功能列表（v0.10.0-beta）

UI 为官方电视客户端（云视听小电视/iBiliTV）1:1 复刻，品牌资源已全部替换为
自研「BiliTV」资产（无官方商标/备案号残留）。

- **12 个本地 Tab**：首页 / 推荐 / 影视 / 动画 / 番剧 / 国创 / 电影 / 纪录片 /
  电视剧 / 直播 / 搜索 / 我的；双层顶栏（气泡行 + tab 行），焦点即选中切页，
  各页数据独立缓存。
- **首页马赛克**：用户卡（登录态/未登录）+ 大卡 + 小卡 + 会员影视榜排行行；
  顶栏右侧时间 + 品牌 logo + 「BiliTV · 开源学习项目」标语。
- **视频播放**：view → cid → playurl → ExoPlayer；360P–720P 全用户可用，
  大会员 1080P/1080P+/4K（DASH 合并音视频轨，失败自动回退）；停滞自愈
  （12s 停滞/15s 缓冲自动换 CDN 或重取 playurl）。
- **弹幕**：视频弹幕 XML 分段拉取（seg.so）+ 自研 DanmakuView 轨道渲染，
  短按 MENU 开关弹幕；重叠检测自动丢弃冲突弹幕。
- **评论**：主评论分页（/x/v2/reply）+ 楼中楼（/x/v2/reply/reply）；
  评论请求与收藏/历史共用风控闸门（同接口 ≥2s 串行、风控码停用 120s），
  分页链式预取自动排队延迟，不丢请求。
- **直播**：直播间列表 → room/player 接口 → 直播流播放；直播间实时弹幕
  WebSocket（danmaku 协议，退出房间即断连，无流量泄漏）。
- **收藏与历史**：收藏夹列表/内容（分页）、观看历史（cursor 分页），
  首页气泡入口 + 「我的」Tab 遥控 TV 页面；全部走风控闸门。
- **登录与大会员**：扫码登录（ZXing 二维码 + 2s 轮询）与 Cookie 导入；
  凭据持久化，所有 API/图片/播放请求自动携带；大会员状态与专属清晰度解锁。
- **遥控验收**：D-pad 全链路焦点导航（tab 行/气泡行/内容区/播放页菜单），
  1280x720 横屏真机回归通过；`logcat -b crash` 无 FATAL。
- **风控纪律**：B 站接口请求 ≥2s 串行闸门；搜索携带 buvid3；412/-352/-509/
  -101/-403 识别与接口级停用。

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
        │   ├── MainActivity.java       # 主页：Tab + 网格 + 搜索 + 设置 + 账号区
        │   ├── LoginActivity.java      # 登录页：扫码（ZXing 二维码）+ Cookie 导入
        │   ├── AuthSession.java        # 登录态：Cookie 解析/持久化/nav 信息/会员标签
        │   ├── PlayerActivity.java     # 播放页：ExoPlayer + DASH 合并 + 停滞自愈 + 会员拦截
        │   ├── BiliClient.java         # B 站 API 客户端（OkHttp + Gson，自动带 Cookie）
        │   ├── Models.java             # API 响应模型（Envelope/View/Playurl/Dash/Nav/...）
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

### Release 构建与签名（构建方式，自 v0.10.0-beta 沿用）

```bash
# 1) 生成 release keystore（本机保存，切勿入库；PKCS12 要求 key 密码 = store 密码）
keytool -genkeypair -keystore ~/tools/bilitv-release.keystore -alias bilitv \
  -keyalg RSA -keysize 2048 -validity 10000 -storepass '<store-pass>' -dname 'CN=BiliTV, ...'

# 2) 凭据写入 ~/.gradle/gradle.properties（仓库外文件，不进 git）：
#    BILITV_STORE_FILE / BILITV_STORE_PASSWORD / BILITV_KEY_ALIAS / BILITV_KEY_PASSWORD
#    （app/build.gradle signingConfigs.release 从属性/环境变量读取）

# 3) 构建（versionName 0.10.0-beta / versionCode 10010）
gradle assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk

# 4) 验证签名
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

注意：release 与 debug 签名不同，真机上需先卸载旧 debug 包再安装 release 包。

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
| `/x/player/playurl` | 播放地址 | ≤720P：`platform=html5&fnval=1`（durl MP4 混流）；≥1080P 需大会员：`platform=pc&fnval=4048`（DASH，4K 加 `fourk=1`） |
| `/x/web-interface/nav` | 登录态/会员信息 | 带 Cookie；`isLogin/uname/face/vipStatus/vipType/vipDueDate` |
| `passport.bilibili.com/.../qrcode/generate` | 二维码生成 | 返回 `url`（二维码内容）+ `qrcode_key` |
| `passport.bilibili.com/.../qrcode/poll` | 扫码轮询（2s） | `code`：86101 未扫 / 86090 已扫待确认 / 86038 过期 / 0 成功（凭据在 **Set-Cookie 响应头**） |
| `/pgc/player/web/playurl` | 会员专享（番剧/课程，`ep_id`） | 响应体为 `{code,message,result}`（**result 非 data**）；非会员 `is_preview=1` 仅试看 |

请求约定：

- **UA 必填**：播放 CDN 地址无 Chrome UA 会 403，所有请求统一携带桌面 Chrome UA；
- **Referer**：统一携带 `https://www.bilibili.com/`，ExoPlayer 的
  HttpDataSource 同样注入 UA/Referer；
- **Cookie**：登录后（SESSDATA/bili_jct/DedeUserID/buvid3/sid）所有请求自动
  携带；pgc 会员判定、1080P+ 鉴权均依赖它，缺失会被当匿名只给试看/720P；
- 响应统一为 `{code, message, data}` Envelope，`code!=0` 视为失败并提示中文原因。

## 登录与大会员

「我的」Tab → 登录，或从播放页会员提示的"去登录"进入登录页：

1. **扫码登录**（默认）：页面展示二维码（ZXing 本地生成），用哔哩哔哩手机
   App 扫码确认即可；2s 轮询，过期自动提示刷新。
2. **Cookie 导入**：切到"COOKIE 导入"面板，粘贴已登录设备的 Cookie 串
   （需含 `SESSDATA` 与 `DedeUserID`），点登录经 nav 接口校验后生效。

测试用 adb 注入 Cookie（免扫码，`LoginActivity` 为 exported）：

```bash
adb -s <device> shell am start -n com.csy.bilitv/.LoginActivity --es cookies "<cookie串>"
```

会员专享内容（番剧/课程）测试：

```bash
adb -s <device> shell am start -n com.csy.bilitv/.PlayerActivity --el ep_id <ep_id>
```

## 已验证环境

- redroid 容器：Android 11（x86_64）、Android 13、Android 14 均安装、启动、
  浏览、播放通过；
- 播放链路（推荐/热门/搜索进详情页 → 起播 → 进度推进 → HOME 后台暂停 →
  回前台恢复 → BACK 退出不崩溃）在 redroid Android 11 上回归通过；
- `logcat -b crash` 无本应用崩溃记录。

## 已知限制

- **匿名链路仅 720P**：未登录时 playurl 只返回 durl（MP4 混流，最高 720P），
  1080P+/4K/DASH 与大会员内容需登录且账号为有效大会员；
- **扫码登录需手机扫码**：无手机时可用 Cookie 导入方式登录（见上）；
- **评论/收藏/历史请求受 2s 闸门约束**：首次加载或链式分页可能有秒级排队
  延迟（风控纪律，属预期行为）；
- **部分视频软解卡顿**：redroid 无硬件解码，个别高码率/特殊编码视频在容器内
  播放头推进缓慢（已有停滞自愈缓解，真机硬解不受影响）；
- 搜索接口依赖 `buvid3` 风控 Cookie，极端情况下仍可能触发 412。

## Roadmap

- [x] 扫码登录 + Cookie 导入（解锁 1080P+ / 4K / DASH / 大会员内容）
- [x] 弹幕获取与渲染（XML 分段弹幕 + 自研轨道渲染，MENU 开关）
- [ ] 播放页选集/分 P 切换（多 `pages` 视频）
- [x] 收藏与历史同步（登录态下，首页气泡 + 我的页）
- [ ] 首页卡片长按快捷菜单（稍后再看等）
- [x] 真机遥控器验收（1280x720 横屏，D-pad 全链路，v0.10.0-beta）

## 免责说明

本项目仅供技术学习与研究，通过公开接口获取内容；B 站相关商标与内容版权归
哔哩哔哩所有。