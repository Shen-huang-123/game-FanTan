# 项目协作

接手先读 [项目交接](项目交接_请新AI先读.md)，然后检查 git status 并按用户的最新指令继续。交接文档可独立阅读，README 用于对外介绍。

- 安卓工程入口在 源码/。修改牌局行为时，以用户确认的规则为准，当前首版的临时规则见交接文档。
- 提交前和完成一轮实质性改动时，运行 pwsh -NoProfile -File .githooks/update-readme-stats.ps1 刷新 README 的协作统计。钩子安装方法见 README。
- 记录构建、模拟器和真机验证各自的结果。新版本使用独立 GitHub Release，附上该版本 APK，并同步 发布/版本记录.md 与 安装包/最新版/。
