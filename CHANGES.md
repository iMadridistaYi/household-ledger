# 来源与修改记录

2026-12-18 · 家庭资产簿 v3.6.2

- 账户管理支持备份后删除无业务记录的误建账户，删除前检查所有月份和版本的关联记录。
- 已停用负债可从所选月恢复。盘点、负债统计、借款进度和还款选择按月判断账户状态。
- 备份格式 11 增加停用区间，兼容此前格式 1–10。升级前请先备份，保留原数据卷和本机配置。

2026-12-17 · 家庭资产簿 v3.6.1 独立分发版

本仓库基于 LuoDi-Nate 和贡献者维护的 [financial-management](https://github.com/LuoDi-Nate/financial-management) 修改，保留原始 NOTICE 和 AGPL-3.0-only 许可。NOTICE 内的历史版本和商业授权联系说明指上游项目。

- 应用改为单家庭自托管的月度资产盘点与收支管理，包含多人核对、按实际到账月统计年终奖、备份恢复及家庭资产规划。
- 此次发布仅包含可独立构建的源代码、测试、配置示例、安装脚本及授权说明。默认关闭外部金价请求，使用单独的 Compose 项目名。首次设置页面增加获取部署口令的说明。
- 前端随附 Chart.js 4.4.0、@kurkle/color 0.3.2 和 ExcelJS，见 [图表组件 MIT 许可](src/main/resources/static/vendor/chart.LICENSE) 及 [ExcelJS MIT 许可](src/main/resources/static/vendor/exceljs.LICENSE)。Java 依赖及版本见 [pom.xml](pom.xml)。
- 若部署修改版供他人通过网络使用，请在服务中向用户提供与实际运行版本一致的完整对应源码。制作源码包时请排除本地配置、账号、私钥和账本。
