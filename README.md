<div align="center">

<img src="app/src/main/res/drawable-nodpi/lvlv_artwork.png" width="96" height="96" alt="驴驴课表图标" />

# 驴驴课表

**山东交通学院专属安卓课表应用** · 一次登录 WebVPN，离线秒开课表、成绩、空教室、培养方案与考试

[![Version](https://img.shields.io/badge/Version-v1.8.3_(92)-1B1B1F?style=flat-square)](https://github.com/cao-gift/sdjtu-timetable/releases)
[![Android](https://img.shields.io/badge/Android-10+-2F5D3A?style=flat-square)](https://lvlv.freeblock.cn)
[![License](https://img.shields.io/badge/License-GPL--3.0-555450?style=flat-square)](LICENSE)
[![Website](https://img.shields.io/badge/官网直连-lvlv.freeblock.cn-FF4A1C?style=flat-square)](https://lvlv.freeblock.cn)

**简体中文** · [English](README_EN.md)

[界面预览](#界面预览) · [交院教务](#交院教务) · [日常体验](#日常体验) · [相比原版](#相比原版) · [安装与构建](#安装与构建) · [隐私与许可](#隐私与许可)

</div>

---

## 界面预览

> 展示图内课程与教师信息已脱敏替换；默认启用 **磨砂玻璃** 主题，可在设置中一键切换 **纸墨** 主题（均支持浅色 / 深色）。

<table>
  <tr>
    <td align="center" width="20%">
      <img src="https://lvlv.freeblock.cn/showcase/01-timetable.jpg" alt="极简周课表" />
      <br /><sub><b>周课表 · 离线秒开</b></sub>
    </td>
    <td align="center" width="20%">
      <img src="https://lvlv.freeblock.cn/showcase/02-grades.jpg" alt="学业成绩与 GPA 趋势" />
      <br /><sub><b>成绩与 GPA 趋势</b></sub>
    </td>
    <td align="center" width="20%">
      <img src="https://lvlv.freeblock.cn/showcase/03-rooms.jpg" alt="实时空教室矩阵" />
      <br /><sub><b>实时空教室矩阵</b></sub>
    </td>
    <td align="center" width="20%">
      <img src="https://lvlv.freeblock.cn/showcase/04-exams.jpg" alt="考试时间轴" />
      <br /><sub><b>考试时间轴与提醒</b></sub>
    </td>
    <td align="center" width="20%">
      <img src="https://lvlv.freeblock.cn/showcase/05-plan.jpg" alt="培养方案离线查" />
      <br /><sub><b>培养方案离线查</b></sub>
    </td>
  </tr>
</table>

---

## 交院教务

应用内置山东交通学院统一门户（`wwebvpn.sdjtu.edu.cn`），校内校外均可直连同步，五项教务共用同一登录会话：

| 模块 | 核心能力 | 离线支持 |
| :--- | :--- | :---: |
| **课表同步** | 课表页顶栏一键同步当前 / 历史学期；自动合并相邻连堂，精准区分课程名与课程号，保留完整地点与自建课程 | 离线可读 |
| **学业成绩** | 按学期汇总成绩与绩点，内置 GPA 趋势图、分数升/降序排列、一键导出中文文件名标准 Excel（`.xlsx`）并系统分享至微信文件传输助手、定时查新成绩通知与「点我翻开」防剧透卡片 | 离线可读 |
| **查空教室** | 默认缓存本日查询结果（次日自动清除，并与桌面空闲教室小组件联动），自动记住常用校区与教学楼（与天气校区联动），支持「此刻起连空推荐」与「按目标起止节次找全段连空自习室」，卡片首行直显「可用至 HH:mm」 | 当日缓存 |
| **培养方案** | 同步旧版强智「培养方案执行计划」，自动联动本地成绩与当前课表展示毕业学分进度，支持按「未修 / 修读中 / 已通过」与学期刻度筛选、点击查看修读状态匹配溯源及导出中文文件名 Excel（`.xlsx`） | 离线可读 |
| **考试安排** | 自动合并当学期「期末考试」与「随堂提前期末」，顶部汇总待考/待定/已结束场次与「下一场」摘要，完整展示考场、座位号与监考老师，课表考试格子显示剩余天数，顶栏支持考前提醒与导出 Excel（`.xlsx`）/ 系统日历（`.ics`） | 离线可读 |
| **自动登录** | 可选开启，使用 Android Keystore（AES-256-GCM）本机加密保存门户凭据；首次登录本地无数据时自动后台一次性同步课表、成绩、考试与培养方案，后续按需手动同步 | 可选开关 |

> [!TIP]
> 交院旧版强智的「教室课表查询」与「培养方案执行计划」均位于学生主页子框架中。若学校改版导致自动跳转失败，可点击「在教务中定位」，手动打开目标页面后再点「读取此页」完成兜底解析。

---

## 日常体验

- **精准课表交互**：一屏看完一整周；左右滑或按住左上角大号周数拖动刻度切换周次；已过去的课程与考试自动柔和变灰（可在课表设置中开关），正在上的课「走时间」并显示剩余分钟，开课前 15 分钟出现倒计时，考试格子底部显示剩余天数；长按空白格子上下拖直接画课。
- **地点简化与作息校准**：自动提取课表高频校区/教学楼前缀，轻点即可隐藏并实时预览（详情与导出保留原地点）；已预置交院上下课时刻（`08:30–11:45`、`13:30–16:45`、`19:00–20:35`）与 2026–2027 第一学期首周日期（`2026-08-24`），支持一键校准周次与法定节假日调休。
- **14 款桌面小组件与实时外观中心**：内置统一 6 种外观风格（纸墨白 / 纸墨黑 / 液态玻璃 / 奶油彩色 / 极简透明 / 自定义壁纸）与独立实例配置，覆盖智能校园信息卡、今日课程（可切明天与融合考试）、明日课表、本周课表网格、课程时间轴、作业待办清单（桌面勾选+60 秒撤销）、当前空闲教室（短时结果+收藏置顶）、近期考试安排、考试倒计时、下一节倒计时、今日进度、学期进度刻度（6 种统计模式）、校园快捷工具箱与校园天气出行；默认开启「课块下雨提示」（无影山 / 长清 / 威海三校区固定坐标，官网边缘节点加速、免定位权限）；支持后台调课变动通知、全局「作业与待办」时间轴（含 7 天「本周负担概览」）、全屏双指缩放看作业附图及截止提醒。
- **小工具、双主题海报与同学约空课**：内置 GPA 目标模拟器（刻度反推均分 & 一键导入本学期在读课）、单节课成本与缺勤安全气囊全局考勤仪表盘；支持导出 1080px 浅纸底/深墨底双主题高清课表长图（自动并排冲突课，可选附带扫码二维码），同学间可互换脱敏课表并自由勾选任意多人组合，点击格子查共同空闲与上课详情。
- **双主题与数据掌控**：默认「磨砂玻璃」、可选「纸墨」，均支持浅色 / 深色与圆形展开切换、Spring 物理弹性动效与 TalkBack 无障碍支持；支持一键直写系统日历、含作业附图的 ZIP 全量备份与三列差异对比安全恢复（失败自动回滚）。

---

## 相比原版

本项目基于开源项目 [augustlies/tangli（烫梨）](https://github.com/augustlies/tangli) 修改，遵循 **GPL-3.0** 协议开源，采用独立包名 `app.lvlv.timetable`（可与原版共存）。

<details>
<summary>展开查看相对原版的主要新增与精简项</summary>

- **交院专属新增**：实时查空教室（节次矩阵与筛选）、培养方案执行计划离线查、期末与提前期末合并时间轴、Android Keystore 本机加密自动登录、连堂自动合并、地点隐藏词组快捷提取与实时预览、课程号显示开关、手动「在教务中定位 → 读取此页」兜底。
- **单校聚焦与精简**：锁定山东交通学院 WebVPN 与旧版强智解析（修复首行课程号误识为课名）；移除多校目录/选校适配器、DNS 广告过滤、VPN 服务及 AI 文本指令（`lvlv://`）功能；底栏精简为「课表 / 设置」，默认启用磨砂玻璃主题并统一全应用 Gauge 组件规范。

</details>

---

## 安装与构建

### 下载安装

1. 前往 **[国内官网（高速直连）](https://lvlv.freeblock.cn)** 或 **[GitHub Releases](https://github.com/cao-gift/sdjtu-timetable/releases)** 下载最新 APK，在 **Android 10+** 设备安装（应用内检查更新优先直连官网并校验清单签名、安装包证书与 SHA-256，不可用时自动回退 GitHub Release）。
2. 打开「设置 → 登录统一门户」登录交院 WebVPN 即可同步数据。

### 本地编译（JDK 17）

```bash
./gradlew assembleDebug        # 构建调试版 APK
./gradlew testDebugUnitTest    # 运行 JVM 单元测试
```

---

## 隐私与许可

- **隐私承诺**：纯学生个人非官方工具，与山东交通学院及教务厂商无关。**无自有云端服务器、无商业广告与行为统计 SDK**，所有学业数据与可选加密凭据仅存于本机。详情见 [隐私声明](https://lvlv.freeblock.cn/privacy.html) 与 [更新日志](CHANGELOG.md)。
- **反馈渠道**：欢迎提交 [GitHub Issue](https://github.com/cao-gift/sdjtu-timetable/issues) 或发邮件至 `3514088137@qq.com`（请附页面与复现步骤）。
- **开源致谢**：基于 [tangli（烫梨）](https://github.com/augustlies/tangli)（© 2026 August Lies）衍生，遵循 [GPL-3.0](LICENSE)；磨砂玻璃风格参考 [Uiverse.io](https://uiverse.io) galaxy 组件（MIT）；二维码基于 ZXing（Apache-2.0）。
