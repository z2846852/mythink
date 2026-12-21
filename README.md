# My Think

My Think 接续 My Soul。Android 内部包名保持 `com.z2846852.mysoul`，原签名不变，版本从 0.1.117 起递增。第一次请安装 My Think 的正式完整 APK 直接覆盖旧应用，**不要先卸载**。安装后「检查更新」只从本仓库查新版本。

<!-- latest-release:start -->
**最新正式版本：[v0.1.207](https://github.com/z2846852/mythink/releases/tag/v0.1.207)**

- **[下载完整 APK](https://github.com/z2846852/mythink/releases/download/v0.1.207/MyThink-release.apk)**
- [差分包及更新清单](https://github.com/z2846852/mythink/releases/tag/v0.1.207) · [历史版本](https://github.com/z2846852/mythink/releases)
- 差分包：10 个
<!-- latest-release:end -->

My Think 的常用栏为「时间线、日记、相册、认知、财务」。相册只查看本机照片与已授权的 Windows 相册，不运行照片备份、不上传或修改相册整理记录。升级前停留在旧工具时自动回到时间线，已有文件和记录不会删除。需要保留旧工具的本机个人记录，可从设置导出 JSON 副本。[导出与数据边界](docs/mytodo-handoff.md)

**电脑相册**：在同一家庭网络打开 Windows 相册，手机进入「相册 → 电脑相册」。首次点「开始配对」，在电脑核对验证码、选择已索引的目录后允许。以后自动查找，不用输入网址。选择已授权的目录，点「筛选」按月份、推测类型、格式和文件大小交叉查找；在 Windows 另行允许读取拍摄信息且索引完成后，可按机型筛选。「浏览照片」可连续滑动，双指调网格大小。点开预览后双击或双指缩放，缩回后左右切图；返回定位到刚看过的照片，「首页」直接回时间线。查看不上传、复核或互传原件。[连接说明](docs/gallery-safety.md#read-only-windows-album)

本仓库只包含应用源码、公共组件快照与合成测试。日记、认知结果和个人记录不在源码仓；签名只通过 Actions Secrets 注入。发版前会校验 APK 与 My Soul 0.1.116 的签名证书、包名、版本和新名称一致。
