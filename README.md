# My Think

My Think 接续 My Soul。Android 内部包名保持 `com.z2846852.mysoul`，原签名不变，版本从 0.1.117 起递增。第一次请安装 My Think 的正式完整 APK 直接覆盖旧应用，**不要先卸载**。安装后「检查更新」只从本仓库查新版本。

<!-- latest-release:start -->
**最新正式版本：[v0.1.185](https://github.com/z2846852/mythink/releases/tag/v0.1.185)**

- **[下载完整 APK](https://github.com/z2846852/mythink/releases/download/v0.1.185/MyThink-release.apk)**
- [差分包及更新清单](https://github.com/z2846852/mythink/releases/tag/v0.1.185) · [历史版本](https://github.com/z2846852/mythink/releases)
- 差分包：5 个
<!-- latest-release:end -->

**TXT 书架**：点「财务」右边的「TXT」，选书名查看简介与目录，再点章节阅读。返回可逐级回到目录和书架，阅读时点 Aa 使用与日记共用的字体设置。使用已有 My Diary 权限，在线读取私仓默认分支的 `txt/index.json` 及同一提交中的章节；点「刷新」更新目录。只读，不并入日记、时间线或上传队列。

**电脑相册**：在同一家庭网络打开 Windows 相册，手机进入「相册 → 电脑相册」。首次点「开始配对」，在电脑核对验证码、选择已索引的目录后允许。以后自动查找，不用输入网址。选择已授权的目录，点「筛选」按月份、推测类型、格式和文件大小交叉查找；在 Windows 另行允许读取拍摄信息且索引完成后，可按机型筛选。「浏览照片」和「按分类看」都可连续滑动，双指调网格大小。点开预览后双击或双指缩放，缩回后左右切图，返回定位到刚看过的照片。看图不同步或删除原件。[连接说明](docs/gallery-safety.md#read-only-windows-album)

本仓库只包含应用源码、公共组件快照与合成测试。日记、认知结果和个人记录不在源码仓；签名只通过 Actions Secrets 注入。发版前会校验 APK 与 My Soul 0.1.116 的签名证书、包名、版本和新名称一致。
