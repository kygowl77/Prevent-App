# 黑域补丁版 (Brevent / Prevent)

黑域补丁版 App，适用于 Android 10/11，其他安卓版本的框架部分不被支持。
本仓库提供 App 源码，并通过 GitHub Actions 编译 APK。ROM 补丁请移步：

- https://github.com/Saint-Theana/Prevent-Q
- https://github.com/Saint-Theana/Prevent-R

以 Magisk 模块形式使用时，把模块里的 `services.jar` 替换为打过补丁的版本，APK 放在 `/system/app/Brevent/Brevent.apk`。

## 2.0：Kotlin + Material 3 Expressive 重写

- 语言：Kotlin。UI 使用 Jetpack Compose + Material 3 Expressive（`MaterialExpressiveTheme`、
  可伸缩顶栏、分段列表、连接按钮组、加载指示器、形状变形）。
- 框架部分（运行在 system_server 内）不依赖任何 AndroidX 库，所有入口都有异常保护，
  避免异常导致 system_server 崩溃。
- 与补丁的接口保持二进制兼容：包名 `me.piebridge.prevent`、入口类
  `me.piebridge.prevent.framework.PreventRunning`、`PreventRunningHook` 接口、广播协议、
  `/data/system/me.piebridge.prevent.{list,conf}` 文件格式都没有变化，可直接覆盖升级。
- Release 版开启 R8 压缩，图标按需加载，列表只重组可见项。

### 主题

设置 → 外观：

- 深色模式：跟随系统 / 浅色 / 深色。Android 12+ 使用系统的应用级夜间模式
  （`UiModeManager.setApplicationNightMode`），Android 10/11 通过覆盖 Activity 的 `uiMode` 配置实现。
- 主题色：动态取色 + 7 种预设色。Android 12+ 的动态取色就是莫奈（`dynamicColorScheme`）；
  Android 10/11 没有莫奈，改为读取壁纸主色（`WallpaperManager.getWallpaperColors`），
  再用 [MaterialKolor](https://github.com/jordond/MaterialKolor) 按 M3 2025 色彩规范生成配色。

## 编译

需要 JDK 17+ 和 Android SDK：

```
./gradlew assembleRelease
```

推送到任意分支都会触发 `.github/workflows/build.yml`，产物 `Brevent.apk` 在 Actions 运行页面的 Artifacts 中下载。

默认用 debug 密钥签名（每台构建机的 debug 密钥不同，覆盖安装可能失败）。
如需固定签名，在仓库 Secrets 中设置：

| Secret | 内容 |
|---|---|
| `KEYSTORE_BASE64` | `base64 -w0 release.jks` 的输出 |
| `KEYSTORE_PASSWORD` | keystore 密码 |
| `KEY_ALIAS` | key 别名 |
| `KEY_PASSWORD` | key 密码 |

本地编译时设置同名环境变量，并用 `KEYSTORE_FILE` 指向 keystore 文件。
