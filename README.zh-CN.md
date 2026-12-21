<div align="center">
  <img src="docs/assets/urban_nightmare_icon.jpg" width="160" height="160" alt="Urban Nightmare" />

# Urban Nightmare

**在 Android 上将《_Limbus Company_》剧情译文直接绘制在游戏原文之上。**

<sub>[English](README.md) · [Русский](README.ru.md) · [Español](README.es.md) · **简体中文**</sub>

[下载 APK](../../releases/latest) · [安装](#安装) · [翻译范围](#翻译范围)
</div>

Urban Nightmare 读取游戏画面，并把译文绘制在英文文本的同一位置，颜色相同、字号相近，看起来就像游戏内置的本地化。它支持共享目录中的任意社区翻译包（简体中文、俄语、西班牙语、法语等）。不修改游戏文件，无需 root，也无需修改客户端。

## 翻译范围

- **剧情：** 章节（Canto）、幕间（Intervallo）和人格故事——对话、旁白、说话人姓名、头衔以及地点标题。
- **第 10 章 RPG 部分：** 底部对话框以及地图上的气泡对话。
- **但丁笔记：** 主题列表和笔记页面。
- **剧情记录（Log）。**

主菜单、战斗、技能、道具、事件界面以及含数字的文本保持游戏原样。

## 工作原理

1. 无障碍服务（Android 11+）截取游戏窗口。截图不会离开手机。
2. ML Kit 在设备上识别英文文本。
3. 每一行都与游戏英文文本匹配，再根据它在本地化文件中的位置，从已安装的翻译包中取出对应译文。
4. 用与背景同色的补丁遮住英文，再在上面绘制译文。

新章节无需更新应用：
- 英文参考文本每 6 小时自动从 GitHub 更新；
- 当前启用的翻译包有新版本时会自动安装。

## 安装

1. 从 [Releases](../../releases/latest) 下载 `UrbanNightmare-<版本>.apk` 并安装。若 Play Protect 提示，请选择“更多详情”→“仍然安装”。
2. 打开 **Urban Nightmare** → **Library** → 选择你所用语言的翻译包 → **Install** → **Set active**。
3. 点击 **“Play translated”**。首次使用时，应用会请求在“无障碍”中开启 **Urban Nightmare** 服务。
   - 如果开关是灰色的：Android 设置 → 应用 → **Urban Nightmare** → ⋮ → “允许受限制的设置”。
4. 再次点击“Play translated”，游戏随即启动。首次运行时，服务需要约一分钟准备英文参考文本。

应用界面目前提供英语和俄语。

系统要求：Android 11 或更高版本，arm64。在 Android 14+ 上效果最佳；在 11–13 上重新读取屏幕时译文会短暂闪烁。

## 构建

需要 JDK 21 和 Android SDK（platform 36.1，build-tools 36.1.0）。

```bash
./gradlew assembleDebug testDebugUnitTest
# 发布版签名从环境变量读取
KEYSTORE_FILE=... KEYSTORE_PASSWORD=... KEY_ALIAS=... KEY_PASSWORD=... ./gradlew assembleRelease
```

屏幕内翻译的代码位于 `app/src/main/java/com/kimght/limbusscreentranslator/seamless/`。内置的英文参考文本由 `scripts/build_en_reference.py` 生成。

## 致谢与许可

- 基于 [kimght/LimbusScreenTranslator](https://github.com/kimght/LimbusScreenTranslator)（GPL-3.0）。本项目为衍生作品，同样以 GPL-3.0 许可发布（见 [LICENSE](LICENSE)）。原始 README 保存在 [docs/readme/upstream_en.md](docs/readme/upstream_en.md)。
- 应用不内置任何译文：译文通过 [Limbus Localization Manager](https://github.com/kimght/LimbusLocalizationManager) 目录从社区翻译包下载，版权归各自作者所有，并遵循其各自的许可（例如 [kimght/LimbusCompanyRuMTL](https://github.com/kimght/LimbusCompanyRuMTL)，CC BY-NC-SA 4.0）。
- 英文参考文本：[x1bViolet/Limbus-Localization-Files](https://github.com/x1bViolet/Limbus-Localization-Files) 的 English 分支，仅用于识别屏幕上的文本，不会显示给玩家。
- 《Limbus Company》及其文本版权归 © Project Moon 所有。本项目为非官方粉丝作品，与 Project Moon 无关。
- 文字识别：Google ML Kit。

---

<sub>本项目在 AI（Anthropic 的 Claude）的部分协助下完成。</sub>
