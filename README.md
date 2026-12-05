# Shizuku（Android 17 兼容版）

基于 [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) **v13.6.0** 源码修改，解决 Android 17（API 37）上的授权问题。

- 版本名：`13.6.1-android17`
- versionCode：`130701`
- compileSdk / build-tools：37 / 37.0.0，targetSdk：36，minSdk：24，NDK：r29（29.0.14206865）

## 改了什么

Android 17 为虚拟设备支持调整了 `IPackageManager` / `IPermissionManager` 的接口签名，Shizuku 内置的按旧 AIDL 预编译的隐藏 API 桩（`rikka.hidden`）调用对不上系统服务，表现为「授权应用管理」列表为空、新授权申请静默失败（上游 issue #2180）。

1. 新增 `common/.../util/PackageManagerCompat.java`：改用系统自带的 `ApplicationPackageManager` 客户端类完成包查询与权限授予/撤销（它的签名永远与当前系统一致），并按「隐藏 API → 公共 API → 旧桩 → `pm` 命令」多级回退。
2. 服务端 `ShizukuService`、`BinderSender`、`ShizukuConfigManager`、`ShizukuUserServiceManager` 的包名/权限调用全部改走该兼容层，覆盖应用列表、授权计数、授权/撤销、客户端绑定校验。
3. 编译目标升到 compileSdk 37 / build-tools 37 / NDK r29。

> targetSdk 保持 36。Android 17 从 targetSdk 37 起强制「本地网络保护」，会封锁 mDNS 与局域网 socket，导致无线调试配对检测不到端口，因此这里刻意不升 targetSdk。

## 编译

```bash
git clone <this repo>
cd Shizuku

# 指定 SDK 路径
echo "sdk.dir=/path/to/android-sdk" > local.properties

# 可选：自定义签名；不配置则回落到 debug 签名
cat > signing.properties <<PROPS
KEYSTORE_FILE=/absolute/path/to/signing.jks
KEYSTORE_PASSWORD=your-password
KEYSTORE_ALIAS=your-alias
KEYSTORE_ALIAS_PASSWORD=your-password
PROPS

./gradlew :manager:assembleRelease
```

产物：`manager/build/outputs/apk/release/shizuku-v13.6.1-android17-release.apk`

需要的 SDK 组件：platform-tools、platforms;android-37.0、build-tools;37.0.0、ndk;29.0.14206865；JDK 21。

## 说明

- 签名与本仓库产物无关，自行生成的签名与原版不同，覆盖安装前需先卸载官方版本。
- `api/` 目录为上游 `Shizuku-API` 子模块内容，已内联到本仓库，便于直接编译。

## License

沿用上游 Apache License 2.0，见 `LICENSE`。
