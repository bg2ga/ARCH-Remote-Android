# ARCH Remote Android

ARCH远程 Android 客户端公开源码，对应版本 `2.4.68`。

## 功能

- ARCH 账号登录与注册
- 设备管理、在线状态和一次性配对
- Android 远程桌面与远程协助
- 屏幕共享、触控协助和安全截图保护
- USB/IP 共享模块
- LiveKit 音视频连接

## 构建环境

- JDK 17
- Android SDK 36
- Gradle Wrapper

构建 Debug APK：

```bash
./gradlew assembleDebug
```

Release 签名通过环境变量提供，不把密钥写入仓库：

```bash
export KEYSTORE_PATH=/absolute/path/to/release.jks
export KEYSTORE_PASSWORD=...
export KEY_ALIAS=...
export KEY_PASSWORD=...
./gradlew assembleRelease
```

## 目录

- `app/`：ARCH远程 Android 主程序
- `usbshare/`：USB/IP 共享模块
- `gradle/`：Gradle Wrapper 配置

## 安全边界

`local.properties`、应用签名库、构建目录和本机 SDK 路径不会上传。不要在提交中存放真实 keystore、密码、Token 或用户数据。
## 公开说明

本仓库用于公开源码浏览、学习和自建部署。仓库中不包含正式签名私钥、生产数据库、用户数据或官方服务器密钥。第三方组件仍遵循其各自许可证。

当前未附加新的开源许可证；除第三方许可证明确授权的内容外，代码版权归项目作者所有。若希望允许第三方修改和再分发，请由作者补充明确的开源许可证。
