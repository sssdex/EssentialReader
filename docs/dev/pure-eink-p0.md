# appCore 纯墨水屏入口

基于 Mupceet/EssentialReader 的 `a80d9b82`（3.26.18），沿用 GPL-3.0。应用 ID 仍为
`io.legato.kazusa.eink`，Debug 增加 `.debug`。comic 与 core 同签名同包名时会覆盖安装。

## 启动与迁移

- `app/src/core/AndroidManifest.xml` 将桌面入口直接指向 `io.legado.app.eink.EInkMainActivity`。
  无需经过欢迎页。原有 Launcher0–6、LauncherW 及 LauncherEInk 只在 comic 注册。
  旧桌面固定快捷方式可能失效，升级后从应用列表重新添加墨本。
- `App.kt` 启动时将 core 的 `eInkMode` 设为 true。旧版即使保存了 false 也不会分流回完整界面。
  切回双模式包时，仍沿用已写入的 true，可在双模式包的“我的”中退出。
- 阅读设置只改变缺省值。已保存的显示状态栏、导航栏偏好优先。阅读菜单展开时仍显示系统栏。
- 书架分组、书签和批注保留。关闭应用自更新和启动备份检查，既有数据库、WebDAV 配置、
  用户进度和书源不清空。此版本不会自动安装上游双模式包。
- 书源列表端口保留。登录、付费、带脚本图片、段评和页内注释不提供操作入口。
  需要登录或验证的书源可能无法取章。未改书源解析器和请求算法。
- 播放服务、Web 服务、旧关联入口、媒体按键接收器与 Google Services 资源生成仅在 comic 装配。
  未移除应用中所有共享 UI、主题引擎和媒体实现，不能据此推断 APK 缩小幅度。

## 复核路径

以新装、升级前已选自定义图标、升级前 eInkMode 为 false 三种状态分别冷启动。
确认桌面只有墨本一个入口，进入书架后依次执行搜索、打开详情、加入书架、阅读、目录跳章、返回书架。
检查“我的”没有完整模式和应用更新，阅读菜单无段评。退出进程后复核阅读位置。

## 验证记录

- 子模块 `eink/lib` 的提交为 `13403ef5b400edecde445d7d33d6e81c30d4e877`。
- `gradlew.bat tasks --all --no-configuration-cache` 成功，耗时 7m 7s。Google Services 资源任务仅在 comic 出现。
- `gradlew.bat :modules:eink:testDebugUnitTest :modules:eink-designsystem:testDebugUnitTest verifyConfigArchitecture --continue --no-configuration-cache --info` 返回 `BUILD SUCCESSFUL in 5m 24s`。JUnit XML 中运行时 99 套 605 个测试、设计系统 11 套 71 个测试，均无失败、错误或跳过。
- 源清单检查确认 main + core 只有一个 MAIN/LAUNCHER。main + comic 的组件、权限及硬件特性名称集合与基线相同。该检查不覆盖传递依赖清单。
- `python scripts/prepare-ui-forks.py` 首次遇到 journal-1 锁冲突。使用独立的 Gradle 缓存重跑，COUI 7m 44s、Mochi 8m 36s 成功。预构建未结束时提前执行的 `:app:compileAppCoreDebugKotlin` 因缺少两个本地 Mochi 产物失败。
- 测试设备随后连接。旧图标升级、实体键实际键值、屏幕波形和前光写入均未验证。
- `gradlew.bat :app:assembleAppCoreDebug --no-configuration-cache --console=plain` 返回 `BUILD SUCCESSFUL in 12m 52s`（208 个任务，20 执行、188 最新）。产物位于 `app/build/outputs/apk/appCore/debug/`：arm64-v8a 84,364,801 字节、armeabi-v7a 83,904,623 字节、universal 90,936,050 字节（debug 未开启 R8/裁剪，不能代表 release 体积）。
- 文石 Leaf5（`ea917f3`）真机冒烟：`adb install -r app-app-core-arm64-v8a-debug.apk` 成功；安装后系统把包置为 disabled（`pm list packages -d` 可见），执行 `pm enable io.legato.kazusa.eink.debug` 后正常。`am start -W -S -n io.legato.kazusa.eink.debug/io.legado.app.eink.EInkMainActivity` 返回 `Status: ok / LaunchState: COLD / TotalTime: 3798`；桌面入口冷启动直达“书架”，底部为书架与我的两个入口；“我的”页没有完整模式、没有应用更新入口；调试夹具 `DebugScenarioActivity --es fixture long-chapter-v1 --es entry bookshelf` 写入测试书，点击封面打开阅读页显示“第一章 稳定翻页 / 1/22 2.3%”，点右侧翻到“2/22 4.5%”。未出现 FATAL EXCEPTION。

## 文石 Leaf5 只读检查

- `adb shell getprop ro.product.manufacturer` 返回 ONYX，品牌 Onyx，型号 Leaf5，Android 13 / API 33，主 ABI arm64-v8a。物理分辨率 1264×1680，密度 300 dpi。
- `adb shell service check eink` 返回 `Service eink: not found`，`getprop sys.eink.mode` 返回空。系统列出 `oec_service` 和 `onyx_device_service`，可见 `/sys/devices/platform/onyx_epdc_fb.0`。这些信息无法证明普通应用能请求指定刷新波形。
- `adb shell cat /system/usr/keylayout/gpio-keys.kl` 中 115、114 分别映射 VOLUME_UP、VOLUME_DOWN，不能据此认定所有侧键最终派发的 Android keyCode。
- `/sys/class/backlight/onyx_bl_br` 和 `/sys/class/backlight/onyx_bl_ct` 的 `brightness` 与 `actual_brightness` 分别同为 20、8，`max_brightness` 均为 32。只做 shell 读取，未写节点，尚无应用进程可写的证据。
- `command -v pidstat` 未找到可执行文件。

## 文件清单

### 删除或移出原源集

- `app/src/main/java/io/legado/app/eink/EinkMainActivity.kt`
- `app/src/main/java/io/legado/app/eink/SourceLoginActivity.kt`
- `app/src/main/java/io/legado/app/eink/bridge/AppUpdateEngineImpl.kt`
- `app/src/main/java/io/legado/app/eink/bridge/ReaderInPageNoteLoader.kt`
- `app/src/main/java/io/legado/app/utils/FirebaseManager.kt`
- `app/src/test/java/io/legado/app/eink/bridge/AppUpdateEngineImplTest.kt`

### 修改

- `app/build.gradle.kts`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/io/legado/app/App.kt`
- `app/src/main/java/io/legado/app/data/repository/ReadSettingsRepository.kt`
- `app/src/main/java/io/legado/app/eink/bridge/BookSourceEngineImpl.kt`
- `app/src/main/java/io/legado/app/eink/bridge/EInkBridge.kt`
- `app/src/main/java/io/legado/app/eink/bridge/ReaderEngineImpl.kt`
- `app/src/main/java/io/legado/app/eink/bridge/ReaderPageSnapshotMapper.kt`
- `app/src/main/java/io/legado/app/feature/reader/legacy/LegacyReaderPaginationStyleFactory.kt`
- `app/src/main/java/io/legado/app/help/LauncherIconHelp.kt`
- `app/src/main/java/io/legado/app/ui/main/MainActivity.kt`
- `app/src/test/java/io/legado/app/data/repository/ReadSettingsMappingTest.kt`
- `app/src/test/java/io/legado/app/eink/bridge/ReaderPageSnapshotMapperTest.kt`
- `app/src/test/java/io/legado/app/help/LauncherSelectionTest.kt`
- `eink-lib`
- `eink-lib/modules/eink/src/main/java/io/legado/app/eink/app/EInkApp.kt`
- `eink-lib/modules/eink/src/main/java/io/legado/app/eink/contract/EINK-PORTING.md`
- `eink-lib/modules/eink/src/main/java/io/legado/app/eink/contract/EInkHostActivity.kt`
- `eink-lib/modules/eink/src/main/java/io/legado/app/eink/contract/README.md`
- `eink-lib/modules/eink/src/main/java/io/legado/app/eink/feature/home/HomeRoute.kt`
- `eink-lib/modules/eink/src/main/java/io/legado/app/eink/feature/home/MineScreen.kt`

### 新增或移入目标源集

- `app/src/comic/AndroidManifest.xml`
- `app/src/comic/java/io/legado/app/eink/EinkMainActivity.kt`
- `app/src/comic/java/io/legado/app/eink/SourceLoginActivity.kt`
- `app/src/comic/java/io/legado/app/eink/bridge/AppUpdateEngineImpl.kt`
- `app/src/comic/java/io/legado/app/eink/bridge/ComicReaderEngine.kt`
- `app/src/comic/java/io/legado/app/eink/bridge/ProductEngines.kt`
- `app/src/comic/java/io/legado/app/eink/bridge/ReaderInPageNoteLoader.kt`
- `app/src/comic/java/io/legado/app/utils/FirebaseManager.kt`
- `app/src/core/AndroidManifest.xml`
- `app/src/core/java/io/legado/app/eink/EinkMainActivity.kt`
- `app/src/core/java/io/legado/app/eink/bridge/ProductEngines.kt`
- `app/src/main/java/io/legado/app/eink/ReaderHostActivity.kt`
- `app/src/testComic/java/io/legado/app/eink/bridge/AppUpdateEngineImplTest.kt`
- `docs/dev/pure-eink-p0.md`
