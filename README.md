# 字幕抓取（TranscriptGrab）

一个只做一件事的安卓 App：在 YouTube 里点「分享 → 字幕抓取」，自动用 yt-dlp 拿到视频字幕，转成纯文字稿，可以复制、分享或存成 txt。

- 优先用作者上传的字幕（中文优先），其次是 YouTube 自动识别的原始语言字幕，最后才是自动翻译。可以点「换字幕轨」手动换。
- 内置 Python 和 yt-dlp（基于 [youtubedl-android](https://github.com/yausername/youtubedl-android)），不需要 Termux。
- 每 3 天自动检查一次 yt-dlp 更新，也可以点「更新 yt-dlp」手动更新。YouTube 改版后旧版 yt-dlp 会失效，遇到报错先更新。

## 用 GitHub 云端编译（不需要电脑）

1. 把整个项目推到你自己的 GitHub 仓库（建议设为私有）。
2. 推送后 GitHub Actions 会自动编译，大约 5～10 分钟。进度在仓库的 **Actions** 页面。
3. 编译成功后，APK 会出现在仓库的 **Releases** 页面，手机浏览器点开下载安装即可。

## 用 Android Studio 编译

用 Android Studio 打开项目根目录，等 Gradle 同步完，运行 `app` 即可。命令行：`./gradlew assembleDebug`。

## 说明

- 只打包了 arm64-v8a 架构（近几年的安卓手机都是），想支持老的 32 位手机，在 `app/build.gradle.kts` 的 `abiFilters` 里加 `armeabi-v7a`。
- 仓库里带了一个固定的调试签名 `app/debug.keystore`，这样每次云端编译出来的新版都能直接覆盖安装。它只适合自用，不要拿它发布到应用商店。
- 网络：App 访问 YouTube 和 GitHub（更新 yt-dlp）都走系统网络，代理需要对本 App 生效。
- 如果编译时报找不到 `io.github.junkfood02.youtubedl-android:library:0.18.1`，把版本号改成 `0.17.4` 再试。
