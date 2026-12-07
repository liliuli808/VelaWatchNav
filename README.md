# VelaWatchNav（Redmi Watch 4/5 蓝牙导航套件）

面向 **个人自用 / 极客侧载** 的 **Android 配套 App (Kotlin + Jetpack Compose) + Xiaomi Vela 快应用** 双端协同导航实现，包名统一为 `com.jichi.velanav`。

## 目录结构

```text
VelaWatchNav/
├── scripts/
│   └── gen_unified_certs.sh          # 一键生成同源 velanav.jks 与 Vela PEM 证书，并打印高德 SHA1
├── watch-quickapp/                   # Xiaomi Vela 快应用工程 (designWidth: 390)
│   └── src/
│       ├── manifest.json             # com.jichi.velanav + interconnect/storage/vibrator/brightness
│       ├── app.ux                    # 全局 interconnect 初始化
│       ├── common/
│       │   ├── bridge.js             # PING/PONG 5s 保活、重连、协议分发与收藏夹持久化
│       │   ├── vibrator.js           # 步行/骑行分级脉冲震动 + 同一路口去重
│       │   └── icons/                # 12 张高对比度转向箭头 PNG（总计约 10.2KB）
│       └── pages/
│           ├── index/index.ux        # 手机连接状态胶囊 + 收藏夹一键发起页
│           └── nav/nav.ux            # HUD 主屏 + Canvas 车头朝上轨迹副屏 + 8s 伪 AOD 防烧屏
└── android-companion/                # Android 原生配套 App (Kotlin + Jetpack Compose)
    └── app/
        ├── libs/                     # 请在此放置小米穿戴互联 SDK: xiaomi_wear_sdk.aar
        └── src/main/java/com/jichi/velanav/
            ├── model/NavModels.kt          # 短键名 JSON 窄带协议 (< 1KB)
            ├── data/FavoriteRepository.kt  # 本地 8 条收藏夹持久化
            ├── nav/RouteProjector.kt       # ENU 米制投影 + [-60m,+500m] 滑动窗口 + Douglas-Peucker 抽稀
            ├── nav/HeadingFusion.kt        # GPS bearing (>=2m/s) 与 TYPE_ROTATION_VECTOR 低通融合
            ├── nav/AMapNaviController.kt   # 高德步行/骑行/电动车算路 + 1Hz 节流 + 室内模拟导航
            ├── wear/VelaWearBridge.kt      # 小米 NodeApi / AuthApi / MessageApi 桥接与自动唤醒
            ├── service/NavForegroundService.kt # 前台常驻保活服务
            └── ui/MainScreen.kt            # Compose 搜点、模式选择、模拟开关与收藏夹管理
```

## 快速构建与真机联调步骤

### 1. 生成同源签名（必须先做）
```bash
chmod +x scripts/gen_unified_certs.sh
./scripts/gen_unified_certs.sh
```
脚本会自动：
1. 生成 `android-companion/app/keystore/velanav.jks` 与 `android-companion/keystore.properties`（Debug 与 Release 共用同一签名）。
2. 导出 `certificate.pem` 与 `private.pem` 至 `watch-quickapp/sign/debug/` 和 `watch-quickapp/sign/release/`。
3. 在终端打印 **高德开放平台注册所需的 `SHA1`**。

### 2. 配置两个外部依赖
1. **高德 Android Key**：在 `android-companion/local.properties` 中添加：
   ```properties
   AMAP_API_KEY=你的高德Android_Key
   ```
   （确保在高德控制台绑定的包名为 `com.jichi.velanav`，SHA1 为步骤 1 打印的值。）
2. **小米穿戴互联 SDK**：将小米穿戴开放平台获取的 `xiaomi_wear_sdk.aar` 放入 `android-companion/app/libs/` 目录。

### 3. 编译与侧载安装
* **Android 端**：用 Android Studio 打开 `android-companion/`，编译并安装 APK；在手机系统设置中开启 **自启动** 与 **省电策略：无限制**。
* **手表端**：用小米 `AIoT IDE` 打开 `watch-quickapp/`（或运行 `npm install && npm run release`）构建 `.rpk`，通过 AIoT IDE / AstroBox / 小米运动健康开发者模式侧载至 Redmi Watch 4/5。
* **重要提示**：若此前安装过不同签名或包名的测试版，请**彻底卸载双端旧应用**后再重装，避免小米运动健康签名校验缓存导致 `interconnect` 返回 `1001/1006`。

### 4. 室内快速联调
打开手机 App → 开启 **「室内模拟导航 (NaviType.EMULATOR)」** → 点击任意收藏地点「出发」→ 手表将自动拉起 `/pages/nav`，即可在室内完整验证 HUD 转向诱导、左滑 `<canvas>` 车头朝上轨迹、分级脉冲震动与 8 秒伪 AOD 暗屏防烧屏。
