# Shizuku（Android 17 兼容版）

> 本仓库 `main2` 分支基于官方 [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) **v13.6.0** 源码，修复了 Android 17（API 37）上「授权应用管理」列表为空的问题，版本号为 **13.6.1**。

[下载最新版 APK](https://github.com/lhj1618GitHub/Shizuku/releases/tag/v13.6.1-main2) · [使用文档](https://shizuku.rikka.app/) · [官方 API](https://github.com/RikkaApps/Shizuku-API)

---

## 本分支说明

`main2` 分支在官方 v13.6.0 基础上做了以下改动：

| 项目 | 说明 |
| --- | --- |
| 版本 | `13.6.1.r1.2650830`（versionName） |
| 核心修复 | 兼容 Android 17（API 37）`getInstalledPackages` 返回类型变更，修复授权应用管理列表为空 |
| 兼容范围 | 用户枚举 `getUsers` 的多版本重载签名 |
| 结构 | `api` 子模块已内联为普通目录，仓库自包含，clone 后可直接构建 |
| 签名 | Android debug 密钥（v2 签名方案） |

> 本仓库的 `main` 分支为另一套修复方案（PackageManagerCompat），`main2` 为反射兼容方案，两者独立、互不影响。

### Android 17 修复详情

**问题根因**

Android 17（API 37）将 `IPackageManager.getInstalledPackages(long, int)` 的返回类型由 `ParceledListSlice` 改为 `PackageInfoList`。由于 JVM 方法描述符包含返回类型，hidden-compat 4.4.0 中预编译的调用在 Android 17 上抛出 `NoSuchMethodError`；其 `NoThrow` 包装捕获异常后返回空列表，表现为：

- 「授权应用管理」中的应用列表空白
- 服务启动时不向客户端推送 binder

此外，`IUserManager.getUsers` 的重载签名在不同 Android 版本上存在差异。

**修复方案**

- 新增 `PlatformApiReflection` 与 `DiscoveryCompat`（位于 `common` 模块）：按「方法名 + 参数类型」反射查找平台方法，**不编码返回类型**，并通过 `getList()` 读取结果，同时兼容新旧两种返回类型。
- 用户枚举同时兼容单布尔与三布尔两种 `getUsers` 签名。
- 替换 `manager` 与 `server` 中所有相关调用点，覆盖授权应用管理、服务发现与 binder 推送路径。

---

## 关于 Shizuku

### 背景

开发需要 root 权限的应用时，最常见的方式是在 su shell 中运行命令，例如用 `pm enable/disable` 来启用或禁用组件。这种方式存在明显缺陷：

1. **极慢**（需要多次创建进程）
2. 需要处理文本输出（**非常不可靠**）
3. 能力受限于可用命令
4. 即使 ADB 权限足够，应用仍需要 root 才能运行

Shizuku 采用了完全不同的方式，详见下文。

### 工作原理

应用调用系统 API（例如 `PackageManager#getInstalledPackages()`）本质上是应用进程与 system_server 进程之间的 IPC，Android 框架使用 `binder` 完成，并借此让服务端获知客户端的 uid/pid 以进行权限检查。

通常，有「管理器」（如 `PackageManager`）就有系统服务进程中的「服务」（如 `PackageManagerService`）。应用只要持有服务的 binder，就能与之通信——应用启动时系统会向其发送各系统服务的 binder。

Shizuku 引导用户以 root 或 ADB 权限启动一个进程（Shizuku server），应用启动时也会收到指向该 server 的 binder。Shizuku 的核心作用是充当中间人：接收应用请求、转发给系统服务、再返回结果（参见 `rikka.shizuku.server.ShizukuService#transactRemote` 与 `moe.shizuku.api.ShizukuBinderWrapper`）。

由此，应用能以更高权限使用系统 API，而调用方式几乎与直接调用系统 API 一致。

---

## 下载与安装

- 使用文档与官方下载：<https://shizuku.rikka.app/>
- 本分支 APK：[GitHub Release v13.6.1-main2](https://github.com/lhj1618GitHub/Shizuku/releases/tag/v13.6.1-main2)

> **安装注意**：本分支 APK 使用 debug 签名，与官方签名不同。若设备已安装官方版 Shizuku，请先卸载后再安装，无法直接覆盖升级。

---

## 从源码构建

由于 `api` 已内联为普通目录，clone 后无需初始化子模块。

```bash
git clone -b main2 https://github.com/lhj1618GitHub/Shizuku.git
cd Shizuku
./gradlew :manager:assembleRelease
# 或调试版本
./gradlew :manager:assembleDebug
```

构建环境（本次发布所用版本）：

| 组件 | 版本 |
| --- | --- |
| JDK | 21 |
| Android SDK Platform | 36 |
| NDK | 29.0.13113456 |
| CMake | 3.22.1 |
| Gradle | 8.14 |

`:manager:assembleDebug` 会生成可调试的 server。可将调试器附加到 `shizuku_server` 进程进行调试。注意在 Android Studio 的 Run/Debug 配置中勾选 **"Always install with package manager"**，以确保 server 使用最新代码。

---

## 开发者指南

### API 与示例

<https://github.com/RikkaApps/Shizuku-API>

### 从 v11 之前版本迁移

> 现有应用仍然可以正常工作。

<https://github.com/RikkaApps/Shizuku-API#migration-guide-for-existing-applications-use-shizuku-pre-v11>

### 注意事项

1. **ADB 权限有限**

   ADB 的权限受系统版本影响而不同，可参见 [Shell 应用的 AndroidManifest.xml](https://github.com/aosp-mirror/platform_frameworks_base/blob/master/packages/Shell/AndroidManifest.xml)。调用 API 前可用 `ShizukuService#getUid` 判断 Shizuku 是否运行在 ADB 用户下，或用 `ShizukuService#checkPermission` 检查 server 是否具备相应权限。

2. **Android 9 起的隐藏 API 限制**

   从 Android 9 开始，普通应用使用隐藏 API 受到限制，请使用其他方式（如 <https://github.com/LSPosed/AndroidHiddenApiBypass>）。

3. **Android 8.0 与 ADB**

   当前 Shizuku server 通过组合 `IActivityManager#registerProcessObserver` 与 `IActivityManager#registerUidObserver`（26+）来确保在应用启动时发送 binder。但在 API 26 上 ADB 缺少使用 `registerUidObserver` 的权限，因此若需在不由 Activity 启动的进程中使用 Shizuku，建议通过启动一个透明 Activity 来触发 binder 发送。

4. **直接使用 `transactRemote` 需谨慎**

   - 不同 Android 版本上 API 可能不同，务必仔细核对。另外 `android.app.IActivityManager` 在 API 26 及之后有 aidl 形式，`android.app.IActivityManager$Stub` 仅存在于 API 26。
   - `SystemServiceHelper.getTransactionCode` 可能无法取得正确的事务码，例如 `android.content.pm.IPackageManager$Stub.TRANSACTION_getInstalledPackages` 在 API 25 上不存在，而存在 `TRANSACTION_getInstalledPackages_47`（此情况已处理，但不排除还有其他情况）。使用 `ShizukuBinderWrapper` 方式不会遇到该问题。

---

## 许可证

本项目代码基于 [Apache-2.0](LICENSE) 许可证提供。

### 例外条款

- **禁止**以任何方式使用下列图片文件（除非用于展示 Shizuku 本身）：

  ```
  manager/src/main/res/mipmap-hdpi/ic_launcher.png
  manager/src/main/res/mipmap-hdpi/ic_launcher_background.png
  manager/src/main/res/mipmap-hdpi/ic_launcher_foreground.png
  manager/src/main/res/mipmap-xhdpi/ic_launcher.png
  manager/src/main/res/mipmap-xhdpi/ic_launcher_background.png
  manager/src/main/res/mipmap-xhdpi/ic_launcher_foreground.png
  manager/src/main/res/mipmap-xxhdpi/ic_launcher.png
  manager/src/main/res/mipmap-xxhdpi/ic_launcher_background.png
  manager/src/main/res/mipmap-xxhdpi/ic_launcher_foreground.png
  manager/src/main/res/mipmap-xxxhdpi/ic_launcher.png
  manager/src/main/res/mipmap-xxxhdpi/ic_launcher_background.png
  manager/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png
  ```

- 就整个项目而言，其并非免费。你**不得**将**你自己**编译的 APK（包括修改后的版本，例如将应用名 "Shizuku" 改为其他名称）分发到任何应用商店（包括但不限于 Google Play Store、F-Droid、Amazon Appstore 等）。
