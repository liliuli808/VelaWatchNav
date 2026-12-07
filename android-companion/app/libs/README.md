# Xiaomi Wearable SDK (`xiaomi_wear_sdk.aar`)

请将小米穿戴开放平台提供的第三方互联 Android SDK（包含 `com.xiaomi.xms.wearable.*` 的 `.aar` 文件）放置在本目录，并命名为：

```text
android-companion/app/libs/xiaomi_wear_sdk.aar
```

说明：
- `app/build.gradle.kts` 已自动配置 `fileTree(dir: "libs", include: ["*.aar", "*.jar"])`。
- 配套代码 `VelaWearBridge.kt` 采用 `com.xiaomi.xms.wearable.Wearable` 的 `NodeApi` / `AuthApi` / `MessageApi` 接口规范；若您下载的 AAR 版本方法签名有细微差异，仅需在 `VelaWearBridge.kt` 一处微调即可。
