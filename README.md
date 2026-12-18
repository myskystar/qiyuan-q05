# qiyuan-q05

启源 Q05 车机开源工具集，包含两个应用（仅源码）：

| 目录 | 应用 | 包名 | 说明 |
|---|---|---|---|
| `cube/` | 启源魔方（车机端） | `com.qiyuanq05.cube` | Android 9 纯 Java 8 车机工具箱：车况遥测、DeepSeek AI 语音控车、仪表投屏、智联声境播报、车外音/行人提示音、音效库、无线推送、本地日志 |
| `helper/` | 启源助手（手机端） | `com.qiyuanq05.helper` | Kotlin + Jetpack Compose：USB OTG / 无线 ADB 工具、应用安装与卸载清理、启源魔方一键安装与授权、车机应用管理、音效无线推送 |

## 说明

- 本仓库仅包含源代码与构建脚本；**图标、音效、字体等二进制资源不在仓库内**，直接构建前请自行准备对应资源文件（`cube/res/` 下的启动图标、`cube/assets/`、`helper/app/src/main/res/` 下的图标等）。
- 不包含任何签名证书/密钥、账号、密码、服务器地址或车辆私有标识；`cube/build_apk.py` 首次运行会在本地生成开发用密钥（已被 `.gitignore` 忽略）。
- 不包含任何 Hook、注入、签名伪造或白名单绕过代码；所有功能均基于 Android 公开 API 与 ADB 常规能力实现。
- 仅用于学习交流与自有车辆调试，请遵守当地法律法规及车辆软件许可；使用风险自负，与任何汽车厂商无关。

## 构建

### 启源魔方（cube）
环境：JDK 17+、Android SDK（build-tools / platform）、Python 3。

```bash
set ANDROID_HOME=<Android SDK 路径>
set JAVA_HOME=<JDK 路径>
python cube/build_apk.py
```
产物：`cube/dist/qiyuan-q05-cube.apk`（若本地存在 `helper/`，会同时复制到 `helper/app/src/main/assets/qiyuan_cube.apk` 作为内置安装包）。

### 启源助手（helper）
环境：JDK 17+、Android SDK（compileSdk 37）、Gradle 9.8+。

```bash
cd helper
gradle testDebugUnitTest assembleRelease
```
产物：`helper/app/build/outputs/apk/release/app-release.apk`（release 默认使用 debug 签名，正式发布请替换为自己的签名配置）。

## 目录结构

```
cube/
  AndroidManifest.xml
  build_apk.py
  src/com/qiyuanq05/cube/...      # 车机端 Java 源码
  res/                            # XML 资源（图标等二进制资源需自行准备）
helper/
  app/src/main/java/com/qiyuanq05/helper/
  app/src/test/java/com/qiyuanq05/helper/CoreEngineTest.kt
```

## 参考数据

`docs/reference/` 收录车机 VHAL 属性表、FD01 配置码解析、`getprop`/Binder 服务清单快照（已脱敏）及原车语音服务 Manifest 等基础参考数据，详见该目录内说明。

## 许可
MIT License，详见 [LICENSE](LICENSE)。
