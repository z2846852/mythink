# My Think 验收

## 生活知识图谱

| ID | 自然语言需求 | 可观察验收条件 | 验收测试 / 覆盖 |
|---|---|---|---|
| THINK-ATLAS-01 | 两个入口使用同一份私仓图谱 | 断网只展示缓存，无缓存不生成数据。旧模型可查，演化页能回到原证据 | [演化与证据](../tools/test-atlas3d.cjs)、真机 |
| THINK-ATLAS-02 | 浏览器只读，手机保留节点反馈 | 共享无投稿接口，旧独立文本不自动发出 | [共享](../tools/test-atlas-lan.cjs)、真机 |
| THINK-ATLAS-03 | 未操作的记录按原意默认采信 | 不产生待确认队列，只有未解决冲突闪烁。确认、过期可选，备注收在证据中 | [冲突和操作](../tools/test-atlas3d.cjs)、真机 |
| THINK-ATLAS-04 | 冲突详情中直接补充说明 | 展示来源与备注框，不用确认或过期代替说明。备注保留原记录并可重试，浏览器只读 | [节点备注](../tools/test-atlas3d.cjs)、[共享](../tools/test-atlas-lan.cjs)、真机 |
| THINK-ATLAS-05 | 点击节点突出直接关联 | 选中点放大高亮，双向邻居、直连边与标签提亮，其他内容半透明，连续点选保持视角和坐标，快捷入口直接读图谱缓存 | [点选](../tools/test-atlas3d.cjs)、真机 |
| THINK-DIARY-01 | AI 日记按年、按篇阅读 | 支持卷前回填索引，不将索引计入热力图，保留同日多篇，不显示旧格式警告或写入操作 | [目录与索引](../app/src/test/java/com/z2846852/mysoul/IndexedDiaryTest.kt)、真机 |
