# 从源码构建听译播放器 1.6（114）

应用包名为 `cn.tingyi.player`，最低 Android 8.0（API 26）。源码包含应用 Java 代码、Android 资源、C/C++ 接口、原生构建配置、赞助入口、示例片段和校验工具。签名私钥、个人配置、预训练权重和构建缓存不在仓库中。

## 准备环境

- JDK 17、Python 3.9 或更高版本，Gradle 8.13（可用随附的 Gradle Wrapper）。
- Android SDK Platform 36、Build Tools 36.0.0、NDK 29.0.14206865。设好 `JAVA_HOME` 和 `ANDROID_HOME`。从上游重新编译原生库时还需 CMake 3.31.0、Ninja 和 Git。
- Windows 建议使用较短的英文路径。以下命令在项目根目录下运行。首次构建需要访问 Gradle、Google Maven 和 Maven Central。

## 快速构建

```powershell
python prepare.py
.\gradlew.bat -PphoneOnly :app:assembleDebug
```

`prepare.py` 使用标准库，从 Maven Central 获取 LibVLC 和 ONNX Runtime 两份 AAR，从本项目的 [1.6 通用 APK](https://github.com/Hibernation0814/TingYi-Player-Android/releases/download/v1.6/TingYi-1.6-114-universal.apk) 提取 7 个原生库。脚本先核对 APK 的 SHA-256，再按 [组件校验清单](components-sha256.txt) 逐个验证文件。已存在但内容不同的组件会让脚本停止。无需下载语音和翻译模型。

已有这些文件时，把两份 AAR 分别命名为 `vlc.aar` 和 `ort.aar` 放在同一目录，直接指定本地文件即可。Gradle 自身和 AndroidX 等依赖仍需准备好。

```powershell
python prepare.py --apk .\TingYi-1.6-114-universal.apk --libs .\downloaded-aars
```

| 产物 | Gradle 命令 |
| --- | --- |
| ARM64 调试版 | `.\gradlew.bat -PphoneOnly :app:assembleDebug` |
| ARM64 发布版，未签名 | `.\gradlew.bat -PphoneOnly :app:assembleRelease` |
| ARM64 和 x86_64 通用发布版，未签名 | `.\gradlew.bat :app:assembleRelease` |

macOS 或 Linux 可用 `sh ./gradlew` 替代 `.\gradlew.bat`。产物位于 `app/build/outputs/apk/`。两个发布版输出路径相同，要保留第一份请在构建第二份前复制。使用自己的签名时，建议选独立测试设备或修改应用 ID，以免影响已安装版本的数据。

## 从上游源码重新编译原生库

以下路线无需下载发布 APK。Windows 下先通过 Android SDK Manager 安装上述 NDK 和 CMake。请在干净的源码目录中执行。脚本会写入 `app/src/main/jniLibs/`。

```powershell
python prepare.py --deps-only
$pkg = Join-Path $PWD "build\native-work\package"
New-Item -ItemType Directory -Force -Path $pkg | Out-Null
git clone --depth 1 --branch v1.9.6 https://github.com/ggml-org/whisper.cpp.git "$pkg\whisper"
git clone --depth 1 --branch v1.2.0 https://github.com/ggml-org/llama.cpp.git "$pkg\llama"
if ((git -C "$pkg\whisper" rev-parse HEAD) -ne '96ec4d9823e9d0211944172da35f9f29134af990') { throw 'Unexpected whisper.cpp commit' }
if ((git -C "$pkg\llama" rev-parse HEAD) -ne '7b923e60af99239b876f33c192b736623ab573cf') { throw 'Unexpected llama.cpp commit' }
.\native\make-native.ps1 -Workers 4
.\gradlew.bat :app:assembleDebug
```

[whisper.cpp](https://github.com/ggml-org/whisper.cpp/tree/96ec4d9823e9d0211944172da35f9f29134af990) 和 [llama.cpp](https://github.com/ggml-org/llama.cpp/tree/7b923e60af99239b876f33c192b736623ab573cf) 的源码需分别放在 `package/whisper` 和 `package/llama`。也可下载对应提交的源码归档解压到这两个目录。原生构建会使用本仓库的 CMake 配置和源文件适配。自行编译的库可能与预编译库的字节不同，后续准备依赖时继续用 `--deps-only`。

## 核验

打出未签名的手机发布版后可运行下列检查。通用版去掉 `--phone`。第二组命令只用 JDK，即可验证 MKV 字幕文本、时间轴、取消与截断文件处理。

```powershell
python checks/inspect_lite.py app/build/outputs/apk/release/app-release-unsigned.apk --phone

$srcDir = "app/src/main/java/cn/tingyi/player"
javac -encoding UTF-8 -d build/host "$srcDir/Captions.java" "$srcDir/MkvText.java" checks/MkvTest.java
java -cp build/host cn.tingyi.player.MkvTest checks/assets
```

`repack-light.py` 是校对轻量模型转换结果的独立工具，需 Python 3.11+ 和 NumPy，常规构建不依赖它。应用实际使用的转换实现为 `TernaryPack.java`。
