# My Think

My Think 接续 My Soul。Android 内部包名保持 `com.z2846852.mysoul`，原签名不变，版本从 0.1.117 起递增。第一次请安装 My Think 的正式完整 APK 直接覆盖旧应用，**不要先卸载**。安装后「检查更新」只从本仓库查新版本。

<!-- latest-release:start -->
**最新正式版本：[v0.1.214](https://github.com/z2846852/mythink/releases/tag/v0.1.214)**

- **[下载完整 APK](https://github.com/z2846852/mythink/releases/download/v0.1.214/MyThink-release.apk)**
- [差分包及更新清单](https://github.com/z2846852/mythink/releases/tag/v0.1.214) · [历史版本](https://github.com/z2846852/mythink/releases)
- 差分包：10 个
<!-- latest-release:end -->

**TXT 书架**：点「财务」右边的「TXT」，选书名，默认看简介，可切换到「大纲」。点「阅读」直接读第一章，也可从目录选章节。返回可逐级回到书籍详情和书架，阅读时点 Aa 使用与日记共用的字体设置。使用已有 My Diary 权限，在线读取私仓默认分支的 `txt/index.json` 及同一提交中的章节。索引中每本可加可选字段 `"outlinePath":"txt/<id>/outline.txt"`，大纲是 UTF-8 纯文本，仅在点「大纲」时读取；未配置或文件不存在时显示「暂无大纲」，不影响章节阅读。书架优先读取本机上次成功的目录，首次无缓存时才自动联网；主动下拉或点「刷新」更新目录，失败保留旧目录。只读，不并入日记、时间线或上传队列。

**电脑相册**：在同一家庭网络打开 Windows 相册，手机进入「相册 → 电脑相册」。首次点「开始配对」，在电脑核对验证码、选择已索引的目录后允许。以后自动查找，不用输入网址。选择已授权的目录，点「筛选」按月份、推测类型、格式和文件大小交叉查找；在 Windows 另行允许读取拍摄信息且索引完成后，可按机型筛选。「浏览照片」和「按分类看」都可连续滑动，双指调网格大小。点开预览后双击或双指缩放，缩回后左右切图，返回定位到刚看过的照片。看图不同步或删除原件。[连接说明](docs/gallery-safety.md#read-only-windows-album)

本仓库只包含应用源码、公共组件快照与合成测试。日记、认知结果和个人记录不在源码仓；签名只通过 Actions Secrets 注入。发版前会校验 APK 与 My Soul 0.1.116 的签名证书、包名、版本和新名称一致。
