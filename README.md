# BiliTV

自研的哔哩哔哩 Android TV / 大屏客户端，包名 `com.wintersold1er.bilitv`。不修改、不重签名官方 APK，也不动官方代码，数据全部来自 B 站公开 Web API；客户端用 Java + AndroidX + Media3（ExoPlayer）从零实现，交互完全按遥控器（D-pad）设计。

做这个项目的原因很简单：想在电视上有一个原生体验的 B 站。官方 TV 版不是所有设备都装得上，行为也是个黑盒；自己写一个，播放、弹幕、登录态每一步都可控。项目还在早期，当前版本 **0.10.0-beta**（versionCode 10010），属内部测试构建，不是正式发布。

## 现在能干什么

- **首页**：顶栏双层结构（气泡行 + Tab 行）。Tab 行共 14 项：12 个文字 Tab（在追 / 精选 / 推荐 / 影视 / 动画 / TV专享 / 蓝色星球3 / 频道 / 番剧 / 国创 / 电影 / 纪录片）焦点即选中切页，可在分区管理页自定义排序和启停；「首页」与推广位「蓝色星球3」是 2 个图片 Tab，不可聚焦、点击进入对应页。搜索、我的在气泡行，直播广场从「我的」覆盖页进入。各页数据独立缓存。UI 布局参照官方 TV 版（云视听小电视），品牌资源全部换成自研的。
- **播放**：view → cid → playurl → ExoPlayer。未登录可用 360P–720P（durl 混流）；1080P / 1080P+ / 4K 需要大会员，走 DASH 合并音视频轨，失败自动回退。停滞会自愈：12s 停滞或 15s 缓冲后自动换 CDN 或重取 playurl。
- **弹幕**：XML 分段拉取 + 自研 DanmakuView 轨道渲染，重叠检测自动丢弃冲突弹幕；MENU 键开关，设置面板可调字号、透明度、速度、显示区域等。直播间支持实时飞行弹幕（WebSocket，退出房间即断连）。
- **评论、收藏、历史**：主评论分页 + 楼中楼；收藏夹与观看历史走 cursor 分页。
- **直播**：直播间列表 → room / player 接口 → 直播流播放。
- **登录**：扫码登录（ZXing 本地生成二维码，2s 轮询）与 Cookie 导入两种方式；凭据持久化，所有 API / 图片 / 播放请求自动携带，大会员状态与专属清晰度随之解锁。
- **遥控器**：D-pad 全链路焦点导航，1280x720 横屏真机与 redroid 容器（Android 11/13/14）均回归通过，`logcat -b crash` 无崩溃记录。

虽然是为 TV 写的，manifest 里 leanback、触屏、gamepad 都不强制，手机 / 平板也能装了调试。

为了不惊动风控，所有 B 站接口请求走 ≥2s 的串行闸门，搜索请求携带 buvid3。副作用是评论 / 收藏 / 历史首次加载可能有秒级排队延迟——这是有意为之，不是 bug。

## 版本脉络

项目经历过几轮内部迭代：最早的内部构建（0.2.0-beta）只做了品牌替换与 release 签名配置；之后重做了弹幕（VOD 多轨弹幕、直播飞行弹幕、弹幕设置面板），并解决了 TV 分辨率适配（UI 锁定 1280x720@240dpi 设计画布，ScaledLayout 等比缩放，PlayerView 改 TextureView 避免缩放下错位）；当前的 0.10.0-beta 合入了分区管理页、直播广场页以及播放 / 详情页的一批细节修正。以上均为内部测试构建，没有正式发过版。

## 代码组织

单模块 Gradle 工程（rootProject 名 bili-tv，只有 `:app` 一个模块），代码都在 `app/src/main/java/com/wintersold1er/bilitv/` 下，没有做多模块拆分，按功能分：

- **页面与入口**：MainActivity（主页与首页 14 项 Tab 导航）、SearchActivity、PlayerActivity、LoginActivity、FavActivity / HistoryActivity（收藏与历史）、LiveSquareActivity（直播广场）、RegionManageActivity（分区管理）
- **网络与登录**：BiliClient（OkHttp + Gson 封装，自动带 Cookie）、AuthSession（Cookie 解析 / 持久化、nav 信息、会员标签）、WbiSigner（WBI 签名）、Models（API 响应模型）、Prefs（清晰度、buvid3 等偏好）
- **弹幕**：DanmakuParser / DanmakuView（VOD 轨道渲染）；LiveDanmakuClient / LiveDanmakuOverlay / LiveDanmakuProtocol（直播 WebSocket）
- **UI 组件**：ScaledLayout / ScaledActivityBase / UiScale（设计画布缩放适配）、KeyboardView / KeywordEditText（电视上的软键盘）、RatioImageView、各类 Adapter
- **风控**：HomeFetchGate（串行闸门、风控码识别与接口级停用）

```
bilibili-tv/
├── build.gradle / settings.gradle   # AGP 8.5.2
├── gradlew / gradle/                # Gradle 8.9 wrapper
└── app/
    ├── build.gradle                 # compileSdk 34 / minSdk 21 / targetSdk 34
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml  # TV banner + LEANBACK_LAUNCHER 入口
        │   ├── java/com/wintersold1er/bilitv/
        │   └── res/                 # layout / values / drawable / font / mipmap
        ├── test/                    # 单元测试：Cookie 解析（AuthSessionCookieParseTest）
        └── androidTest/             # 仪器化测试：AuthSession 持久化（AuthSessionPrefsTest）
```

## 构建与安装

需要 JDK 17 和 Android SDK（compileSdk 34）。Gradle 用仓库自带 wrapper（8.9），不用另装。

```bash
# 构建 debug
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk

# 安装并启动
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.wintersold1er.bilitv/.MainActivity

# 登录页是 exported 的，方便调试
adb shell am start -n com.wintersold1er.bilitv/.LoginActivity
```

在 redroid 容器里跑的话，先 `adb connect 127.0.0.1:5555`（或对应端口），安装启动时加 `-s <序列号>`。D-pad 可以用 `adb shell input keyevent KEYCODE_DPAD_UP/DOWN/LEFT/RIGHT` 模拟，KEYCODE_DPAD_CENTER 等同 OK；回归观察用 `adb logcat -b crash -d`，本应用应该无输出。

测试用注入 Cookie（免扫码）：

```bash
adb shell am start -n com.wintersold1er.bilitv/.LoginActivity --es cookies "<cookie串>"

# 会员专享内容（番剧/剧集）调试，直接指定 ep_id 起播：
adb shell am start -n com.wintersold1er.bilitv/.PlayerActivity --el ep_id <ep_id>
```

### Release 签名

release buildType 引用 signingConfigs.release，凭据从环境变量或 `~/.gradle/gradle.properties`（仓库外文件）读取，不入库：

| 变量 | 用途 |
|---|---|
| BILITV_STORE_FILE | keystore 路径 |
| BILITV_STORE_PASSWORD | keystore 密码 |
| BILITV_KEY_ALIAS | key 别名（未配置时默认 bilitv） |
| BILITV_KEY_PASSWORD | key 密码 |

```bash
./gradlew assembleRelease
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

注意 release 与 debug 签名不同，真机上要先卸载旧包再装 release 包。

## 接口备注

全部走 `https://api.bilibili.com` 与 `passport.bilibili.com` 的公开接口，几个值得记录的坑：

- 所有请求必须带桌面 Chrome UA 和 `Referer: https://www.bilibili.com/`，播放 CDN 地址无 UA 会 403；ExoPlayer 的 HttpDataSource 同样注入这两个头
- 搜索接口 `/x/web-interface/search/type` 需要 buvid3 Cookie，否则 412
- playurl 清晰度：≤720P 用 `platform=html5&fnval=1`（durl 混流）；≥1080P 用 `platform=pc&fnval=4048`（DASH，4K 加 `fourk=1`），且需要大会员
- 扫码登录轮询 qrcode/poll 的返回码：86101 未扫 / 86090 已扫待确认 / 86038 过期 / 0 成功，凭据在 Set-Cookie 响应头里
- 会员专享（番剧 / 课程）走 `/pgc/player/web/playurl`，响应体是 `{code, message, result}`，字段是 **result 不是 data**；非会员 `is_preview=1` 仅试看
- 响应统一 `{code, message, data}` envelope，`code != 0` 一律视为失败并提示中文原因

## 已知限制

- **匿名只到 720P**：未登录时 playurl 只返回 durl；1080P+ / 4K / DASH 与大会员内容需要登录且账号是有效大会员
- **扫码登录需要手机**；没有手机可以用 Cookie 导入（需含 SESSDATA 与 DedeUserID）
- **2s 风控闸门**会让首次加载与链式分页出现秒级延迟，属预期行为
- **redroid 无硬解**，个别高码率视频在容器内播放头推进缓慢（有停滞自愈缓解，真机硬解不受影响）
- 搜索依赖 buvid3，极端情况下仍可能触发 412
- 部分入口与风控边界还在打磨，偶发服务端槽位不下发之类情况，后续版本修

## 接下来想做的

- 播放页选集 / 分 P 切换（多 pages 视频）
- 首页卡片长按快捷菜单（稍后再看等）

## 免责说明

本项目仅供技术学习与研究，内容通过公开接口获取；B 站相关商标与内容版权归哔哩哔哩所有。