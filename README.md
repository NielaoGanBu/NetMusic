# 网络音乐机 Net Music（Minecraft 26.4.1 Fabric 移植版）

在 Minecraft 里放网易云和 QQ 音乐，附近的人一起听。

这是 [TartaricAcid/NetMusic](https://github.com/TartaricAcid/NetMusic) 的**非官方**移植，从 `26.1-fabric` 分支改到 Minecraft 26.4.1，又加了一些功能。原作者没有参与，用这个版本遇到问题请在本仓库反馈，不要去打扰原作者。

它和 [ming-sc/NetMusic-Forward](https://github.com/ming-sc/NetMusic-Forward) 也不是同一个项目。

*Unofficial Fabric port of Net Music for Minecraft 26.4.1. Not affiliated with the original authors.*

## 比原版多了什么

- **搜歌**：在唱片机界面里直接搜网易云和 QQ 音乐
- **歌单**：一台唱片机最多放 200 首，可以用分享链接导入，有四种播放模式
- **进度**：可以拖动，大家听到的是同一个位置
- **背景音**：走远以后变成背景音，音量随距离怎么变可以自己画曲线
- **悬浮歌词**：有多种效果，位置和大小可以调，也可以固定在一个地方
- **走远不停**：每台唱片机单独设，附近没有人也继续放，默认关
- **账号**：在服务器上扫码登录，全服共用

![声音设置](docs/sound-settings.png)

## 安装

需要 Minecraft 26.4.1、Fabric Loader 0.20 以上、Java 25 和 Fabric API。

服务器和每个玩家都要装。`mods` 文件夹里只能留一个 netmusic 文件，更新时先删掉旧的。

目前没有提供编译好的文件，需要自己编译。

## 登录音乐账号

只有服主能登录。在游戏里或控制台执行：

| 命令 | 作用 |
| --- | --- |
| `/netmusic login 163` | 扫码登录网易云 |
| `/netmusic login qq` | 用 QQ 扫码登录 QQ 音乐 |
| `/netmusic login wechat` | 用微信扫码登录 QQ 音乐 |
| `/netmusic account` | 查看登录状态 |
| `/netmusic account renew` | 续期 |
| `/netmusic logout 163`、`/netmusic logout qq` | 退出登录 |

- 登录命令后面可以加玩家名，二维码会显示给那个玩家
- 网易云扫码有时会被风控拒绝
- 能放哪些歌，看登录的账号有没有会员
- **登录信息存在服务器的 `config/netmusic-accounts.json`，等同于你的账号，不要发给别人，也不要上传**

## 编译

需要 JDK 25。

```bash
./gradlew build -x test
```

成品在 `build/libs/`，用文件名以 `-all.jar` 结尾的那个。`src/testmod` 只用来在本机测试，不会打包进去。

## 使用前请知道

- 本项目和网易云音乐、QQ 音乐没有任何关系，用的是它们没有公开说明的接口，随时可能失效，账号也有被限制的风险
- 只供学习和朋友之间自用，不要用来商用，也不要用来下载或传播音乐。歌曲的版权属于原权利人，请支持正版
- 如果有内容侵犯了你的权利，请在 Issues 里告诉我

## 许可证

沿用原项目的双重许可证：

- **代码**：[BSD 3-Clause](LICENSE)，Copyright (c) 2026, TartaricAcid and contributors。移植和新增的代码也用这个许可证
- **贴图、模型、音效等资源**：[CC BY-NC-SA 4.0](LICENSE-ASSETS)，**不能商用**。贴图、模型和音效都是原项目的，没有改动；语言文件改过，用同样的许可证
- `error.ogg` 来自 [freesound.org](https://freesound.org/people/ecfike/sounds/135125/)，CC0 1.0

编译时会打包进去的第三方库，许可证全文在 [`src/main/resources/licenses`](src/main/resources/licenses)：

| 库 | 用途 | 许可证 |
| --- | --- | --- |
| mp3spi、JLayer、Tritonus | MP3 解码 | LGPL 2.1 |
| jFLAC | FLAC 解码 | BSD |
| [javasound-aac](https://github.com/Tianscar/javasound-aac)（基于 JAAD） | AAC 解码 | Apache 2.0 |
| [ZXing](https://github.com/zxing/zxing) | 生成登录二维码 | Apache 2.0 |

## 鸣谢

原作者和贡献者：TartaricAcid、IMG、郝南村、琥珀酸、帕金伊、SQwatermark，以及[其他贡献者](https://github.com/TartaricAcid/NetMusic/graphs/contributors)。
