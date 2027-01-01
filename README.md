# 双人对战棋局 · Board Games

一台手机两个人轮流下，或者两台手机蓝牙直连对战。八款棋类，联机时还能边下边聊。

**下载：[board-games-v1.14.apk](./docs/board-games-v1.14.apk)**（141 KB · Android 5.0+ · 已签名）

下载页与截图见 `docs/index.html`（部署到 GitHub Pages 后即可在线访问）。

| 棋类 | 说明 |
| --- | --- |
| 五子棋 | 17×17，横竖斜连成五子即胜 |
| 五子棋 · 快手版 | 同上，每手 30 秒，超时判负；悔棋不重新计时 |
| 黑白棋 | 8×8 翻转棋，终局子多者胜 |
| 四子棋 | 竖落子、横竖斜连四即胜 |
| 井字棋 | 3×3 三连即胜 |
| 点格棋 | 轮流画线，封住方格得分并继续落手 |
| 中国象棋 | 9×10，红先黑后，将死或困毙对方即胜 |
| 国际象棋 | 8×8，白先黑后，易位/吃过路兵/升变，将死即胜 |

## 特点

- **同屏轮流**：一台手机两人下，落子、悔棋、结算都有动画。
- **蓝牙联机**：系统蓝牙配对后，一台开房、一台加入，走 RFCOMM 直连，不经过服务器、不需要网络。
- **每局重新选先手**：开局、再来一局、重开都会重新问谁先手，不沿用上一局。
- **悔棋规则**：只能悔自己刚下的那一手，每手限一次。
- **重开需对方同意**：同意则不计输赢；未分胜负退出返回大厅按认输记账。
- **战绩分两层**：按「对手 + 棋局」分开记，两台手机互相同步。
- **联机聊天**：独立面板，聊天不暂停对局与倒计时；应用内横幅 + 未读数字 + 后台系统通知。
- **全部本地运行**：不联网、不注册、不收集数据。

## 目录

```
docs/                     GitHub Pages 下载页
  index.html
  board-games-v1.14.apk
  shots/*.webp
android/                  可重建的 Android 工程（无需 Gradle）
  AndroidManifest.xml
  build.sh                aapt2 → javac → d8 → zipalign → apksigner
  java/com/doubao/boardgames/
    MainActivity.java     WebView 壳 + 系统通知
    BtLink.java           RFCOMM 蓝牙链路
  assets/index.html       单文件网页应用（游戏全部逻辑）
  res/mipmap-*/           图标与通知小图标
双人对战棋局.html          网页版（与 assets/index.html 相同）
```

## 自己构建

签名密钥（`android/keystore.jks`）未纳入仓库，自行构建时用自己的 keystore 替换，或把 `build.sh` 里的 `apksigner` 步骤换成你的签名配置。

需要 JDK 与 Android SDK build-tools（aapt2 / d8 / zipalign / apksigner）。

```bash
cd android
bash build.sh          # 产物：../双人对战棋局.apk
```

版本号改 `AndroidManifest.xml` 的 `android:versionCode` / `android:versionName`，并同步更新 `docs/` 里的 APK 与页面上的版本徽章。

## 许可

个人项目，仅供学习和自用。
