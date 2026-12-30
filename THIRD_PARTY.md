# 第三方组件与模型

[组件和来源清单](notices/components.txt) 列出了本版本使用的上游项目、模型来源及文件格式。下表链接到项目随附的许可文本。

| 组件 | 用途 | 许可与声明 |
| --- | --- | --- |
| LibVLC for Android 3.7.8 | 播放 | [VideoLAN](app/src/main/assets/licenses/vlc-license.txt) · [对应版本及源码包](https://repo.maven.apache.org/maven2/org/videolan/android/libvlc-all/3.7.8/) |
| Whisper 和 whisper.cpp | 本地语音识别 | [Whisper](app/src/main/assets/licenses/whisper-license.txt) · [whisper.cpp](app/src/main/assets/licenses/whisper-cpp.txt) |
| Silero VAD | 语音检测 | [Silero](app/src/main/assets/licenses/silero-license.txt) |
| PP-OCRv4 和 ONNX Runtime 1.23.2 | 画面文字识别 | [Paddle](app/src/main/assets/licenses/paddle-license.txt) · [ONNX Runtime](app/src/main/assets/licenses/onnx-license.txt) |
| OpenCC | 繁体转简体词表 | [OpenCC](app/src/main/assets/licenses/opencc-license.txt) |
| llama.cpp | 本地翻译推理 | [llama.cpp](app/src/main/assets/licenses/llama-cpp.txt) |
| 腾讯 Hy-MT2 | 可选离线翻译 | [高精度模型许可](app/src/main/assets/licenses/HY-License.txt) · [轻量模型许可](app/src/main/assets/licenses/HY-Light-License.txt) · [声明](app/src/main/assets/licenses/Notice.txt) |
| Android NDK r29 | 原生工具链和运行库 | [NDK](notices/NDK-NOTICE.txt) · [工具链](notices/NDK-toolchain-NOTICE.txt) |

AndroidX、Kotlin 及其他构建依赖见 [应用构建配置](app/build.gradle)。模型通过应用按需下载或从旧版安装包导入。使用联网翻译时，文字交由所选服务处理。项目与所列服务及模型提供方没有赞助或背书关系。
