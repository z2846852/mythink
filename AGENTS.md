# My Think 开发约定

默认直接提交 main，不未经同意新开 PR。保留 Android `com.z2846852.mysoul`、历史应用数据结构和原固定签名；禁止提交密钥、口令或个人数据。正式 APK 只发本仓库。正式构建与测试分离。不得把源代码提交视为可安装，也不得在 My Think 签名包验证前归档旧仓。

## 2026-12-06 正式切换
My Dev → My Plan（z2846852/myplan）；My Soul → My Think（z2846852/mythink）。旧仓库仅供历史追溯，禁止向其提交新业务代码或写入个人数据。新仓库直接提交 main（除非明确授权 PR），自动出包和独立测试分别检查同源 SHA，保留原包名、签名、版本及差分升级。遵循 [MyKit AGENTS](https://github.com/z2846852/mykit/blob/main/AGENTS.md)、[发布规范](https://github.com/z2846852/mykit/blob/main/docs/android-release.md)、[需求协议](https://github.com/z2846852/mykit/blob/main/docs/requirements.md)。中央反馈唯一源为私有 [My Diary](https://github.com/z2846852/mydiary/blob/master/data/mydev/requirements/inbox.json)，target_repo 使用新仓库名；保留原 FB ID、历史证据、认领规则。先 CAS 认领，再开发；main 合入即待审核并释放认领，CI 另记，禁止未验证即宣称完成。个人数据及凭据禁止提交公开仓。公共组件登记按 MyKit 快照规范处理。
