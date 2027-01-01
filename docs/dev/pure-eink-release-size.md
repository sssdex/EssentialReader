# appCore Release 体积测量（P1-A 阶段结论）

对应版本 `v0.1.4-p1a`，基于 `v0.1.3-p1b2`。

## 结论

在不把完整模式 UI / 漫画 / 听书 / AI 等源码整块迁出 `main` 源集的前提下，
`appCoreRelease`（R8 混淆 + 资源裁剪，core 变体已不含 Google Services、
Firebase、ML Kit、ONNX Runtime 等 comic 专属依赖）已经达到 P1-A 的体积目标：

| 产物 | 字节 | MiB | 目标（3.26.16 基线） |
|---|---:|---:|---:|
| app-core-arm64-v8a-release-unsigned.apk | 15,365,806 | 14.65 MiB | < 18.8 MiB ✅ |
| app-core-armeabi-v7a-release-unsigned.apk | 14,905,628 | 14.21 MiB | — |
| app-core-universal-release-unsigned.apk | 21,937,055 | 20.92 MiB | < 25.0 MiB ✅ |

> 无 `RELEASE_STORE_FILE` 属性时 release 产物为 unsigned，仅作体积与 R8 验证；
> 真机安装验证仍走 debug 包。MiB 按 1024×1024 换算。

## 结构数据（arm64-v8a unsigned）

- dex：3 个（classes.dex / classes2.dex / classes3.dex），未压缩 16,096,840 B，
  压缩后 7,269,700 B；`dexdump -f` 统计类描述符 **14,813** 个
  （9863 + 4944 + 6）。
- 原生库：5 个，未压缩 2,089,344 B（arm64；universal 含 20 个条目共 8,507,944 B）。
- 资源：`resources.arsc` 2,739,068 B；`assets/` 3,185,980 B。
- APK 解压后总内容 26,568,186 B；APK 文件 15,365,806 B（压缩后）。

## 改动

- `app/src/main/AndroidManifest.xml`：给 `.eink.EInkMainActivity` 的 activity 声明加
  `tools:ignore="Instantiatable"`。原因：该类定义在 `core`/`comic` 变体源集（P0 迁移），
  变体 lint 无法从主清单解析到类，`lintVitalAppCoreRelease` 误报 fatal error 导致
  Release 构建失败；类真实继承 `ReaderHostActivity : EInkHostActivity :
  AppCompatActivity`，debug 构建与 Leaf5 真机已运行验证。Release 构建随后
  `BUILD SUCCESSFUL in 5m 14s`。

## 未实施 / 可继续项

- P1-A 计划中的“把漫画/听书/AI/视频/WebView/Firebase/完整模式 UI 整体迁入 comic
  源集并删除对应依赖”未实施：涉及 2000+ Kotlin 文件的源集搬迁与引用清理，风险高；
  当前 Release 体积已满足验收目标，故先记录测量结果。
- 进一步瘦身方向：把 `app/src/main/java/io/legado/app/ui/` 等完整模式页面迁到
  `comic` 源集、把媒体/WebView/Ktor 依赖改为 `comicImplementation`，预计可再降
  dex 与资源占用，但需要完整回归。
- 未在真机安装 unsigned release；签名需要 `RELEASE_STORE_FILE` 等 Gradle 属性。
