# 记账本（Cashbook 手机端）v1.0.10 / 桥接服务 v1.3.0

给群晖上的 **Cashbook 记账本** 做的原生安卓 App，配套一个部署在群晖上的轻量桥接服务。
手机上能记账（断网也能记）、看流水、看统计、备份恢复，数据仍然只存在你自己的 Cashbook 数据库里。

```
手机 App（原生 Kotlin，com.doubao.cashbook v1.0.10）
        │  HTTP + JWT（Cashbook 自己签发的 token）
        ▼
群晖 cashbook-bridge :8092  （CashbookBridge/1.3.0，纯标准库 Python）
        │  透传 /api/entry/*，外加 summary/calendar/stats 聚合、小票、类型批量改名、备份恢复、APK 分发
        ▼
群晖 cashbook4 :9090  →  cashbook_db（PostgreSQL）
```

## 一、已经部署好的部分（群晖）

| 项目 | 值 |
| --- | --- |
| 桥接服务目录 | `/volume1/docker/cashbook-bridge` |
| 容器名 | `cashbook-bridge`（`restart: unless-stopped`，开机自启） |
| 端口 | `8092` |
| App 默认地址 | `http://kx8808.asia:8092`（域名与 NAS 同 IP，内网直接可用） |
| 上游 | `CB_URL=http://192.168.31.173:9090` |
| 安装包目录 | `/volume1/docker/cashbook-bridge/releases`（容器内 `/app/releases`） |
| 服务器备份目录 | `/volume1/docker/cashbook-bridge/releases/backups`（保留最近 6 份） |
| 健康检查 | `GET /api/ping` → `{"c":200,"d":{"bridge":"cashbook-bridge","version":"1.3.0",...}}` |

常用命令（NAS 上需要 sudo）：

```bash
cd /volume1/docker/cashbook-bridge
sudo /usr/local/bin/docker compose up -d --build   # 改完 app.py 后重建
sudo /usr/local/bin/docker logs --tail 50 cashbook-bridge
```

本地改完 `cashbook-bridge/app.py` 可用 `cashbook-bridge/deploy_bridge.ps1` 一条命令上传 + 重建（分块 base64 + sudo cp + compose build）。

## 二、手机端安装与更新

安装包：`dist/记账本-v1.0.10.apk`（release 签名，5.2 MB，versionCode 11）

- 包名 `com.doubao.cashbook`，minSdk 24（Android 7+），targetSdk 34
- 首次打开填：桥接地址（默认已填 `http://kx8808.asia:8092`）、Cashbook 前台账号密码（不是后台 admin）
- token 本地保存 30 天，到期才需重新登录
- **应用内自动更新**：App 启动时静默查 `GET /api/app/version`，有新版弹「发现新版本 → 立即更新」，下载完直接调起安装器；「我的 → 检查更新」可手动触发
  - 第一次自动安装前，系统会要求给「记账本」打开「允许安装未知应用」，开一次即可
  - 换 release 签名后与旧 debug 包签名不同，需先卸载再装

发布新版（一条命令：改版本号 → 打包 → 上传 → 写 latest.json）：

```powershell
cd cashbook-bridge
.\publish.ps1 -SudoPass '你的sudo口令' -Version 1.0.8 -VersionCode 9 -Notes "本次改动说明"
```

## 三、App 功能

- **记账**：数字键盘、支出/收入/不计收支 三个方向切换、分类标签、支付方式、名称/备注、改日期；
  小票支持**多张**（拍照 或 相册多选），已附加的小票以 `小票 N ✕` 逐张列出、点 ✕ 单张删除、长按清空；顶部实时显示今日支出/今日收入/本月支出
- **离线记账**：没网（或连不上桥接）时点保存，这一笔先存在手机里，顶部出现「手机里有 N 条还没上传」；**重新联网后自动上传**，也会在下次打开 App、回到记账页时自动补传，「我的 → 离线记账（待上传）→ 立即上传」可手动催。分类/支付方式有本地缓存，断网也能选
- **离线登录**：登录成功一次后，本机只保存密码的加盐 SHA-256（不存明文）；之后没网也能用同一个账号密码进入 App，顶部显示「离线模式」并提示已存几条。登录页会显示「本机已保存离线登录（用户名）」；token 被服务端拒绝时只提示、**不会自动退登**（避免把没网的用户锁在外面）
- **恢复网络自动登录**：登录成功时用 Android Keystore 的 AES 密钥把密码加密存在本机（不落明文）。离线进入后**一恢复网络就自动重新登录**并补传离线记账，不用再手点登录；「我的 → 离线记账」卡片会显示「本机已记住登录 / 还没记住登录」，没记住时去登录页输一次密码即可
- **流水**：月历（每天显示当日支出金额），点某天看明细；点记录可改金额/分类/支付方式/备注，对话框里可**加小票（支持批量）**和**删单张小票**（流水保留），列表行带 `📎N` 标记
- **统计**：月度收入/支出/结余、每日支出折线、分类占比、支付方式占比（已平账的记录不计入）
- **备份与恢复**：三入口——备份到手机（存 `Download/记账本备份/`，同时在服务器留一份）、从手机备份恢复（应用内列表，不用系统选择器）、服务器备份（最近 6 份，可下载恢复到手机）；备份包含全部账本流水 + 小票图片
- **我的**：多账本切换与新建、桥接地址修改、检查更新、平账（金额相同的支出与收入一键抵消）、离线待上传、退出登录

### 未收到的账（应收挂账）

Cashbook 没有应收/应付模块，用「**不计收支**」这个流水方向挂账，收入统计不会被虚增：

1. 钱还没到：记账页切到 **不计收支** → 填金额 → 分类选「转账」（或自建「应收挂账」）→ 名称/备注写清 `东兴区管道 甲方欠 12000，月底结`
2. 钱到了：记一笔 **收入**，分类按业务，备注写 `东兴区管道 收 12000（原挂账）`；再把那条「不计收支」的备注补一句 `已收 2027-01-15`，或者直接删掉

这样「今日/本月收入」只统计真实到账的钱，欠款单独挂在流水里，随时翻得到。v1.0.8 起手机 App 也能记这个方向（之前只能在网站 `:9090` 记）。

### 统计页：从汇总直接点到单笔（v1.0.10）

统计页按方向筛选（全部 / 支出 / 收入 / 不计收支）后，下面任一位置点开都是**当月明细**，明细里点单笔就能改金额、方向、分类、支付方式、备注，也能删：

- 总览里的「收入」「支出」「结余」数字 → 该方向当月全部流水（结余=支出+收入）
- 「不计收支 ¥x · n 笔」这行 → 当月不计收支流水
- 分类占比里每一行 → 该分类当月流水
- 支付方式里每一行 → 该支付方式当月流水

明细弹窗标题带笔数与合计（如「支出 · 商户消费 · 5 笔 ¥1234.00」），改完自动重算占比与走势。编辑/删除逻辑与流水页共用同一套（`FlowDialogs.kt`）。

### 分类 / 支付方式与网站双向同步

Cashbook 没有独立的"分类表"，分类来自流水里用过的值（`distinct industryType`）。App 因此不做本地名单，全部以网站为准：

- 记账页每次回到前台、切支出/收入、存完一笔都会重新拉 `/api/types`，**网站上新增的分类会自动出现**
- 长按某个分类/支付方式 → 菜单：
  - **重命名（网站一起改）**：调 `/api/types/update`，把该账本所有流水的旧名批量改成新名，提示「已改 N 条」
  - **删除（记录并入其它分类）**：同样调用批量改名，把该分类并入「未分类」或你选的另一个分类，记录不会丢
- `＋ 自定义` 只是"待用名"（标签带 ✳），存一笔后这个分类就会进入网站的分类列表

> 已修问题：v1.0.2 之前记账页只显示 3 个分类（少「转账」「微信红包（单发）」）。原因是 Cashbook 上游 `type/getAll` 用 `distinct(industryType)` 只挑一行，同一分类在支出和收入都用过时只会归到其中一个方向。桥接 1.2.0 起改为按 `支出/收入/不计收支` 三个方向分别查询后再合并，现在支出 5 个、收入 9 个分类与网站完全一致。

### 备份 / 恢复细节

- 备份包是 zip：`backup.json`（账本、全部流水、统计）+ `invoices/<原文件名>`（小票图片），行内 `invoices` 字段记录归档路径
- 恢复**只新增、不删除**：默认 `skipDuplicate=1`，按「日期+收支方向+金额+名称+分类+支付方式」指纹跳过重复；备份里本身重复的 4 条会正常入库
- 恢复时先建流水（拿到新 id），再把小票按 `<bookId>-<flowId>-<时间戳>-<序号>` 传到新流水上
- 服务器上的备份自动保留最近 6 份（`KEEP_BACKUPS`）
- 上游缺失的小票（数据库里有名字、`invoice/show` 却取不到图的）会在备份里跳过并计入 `missingInvoices`

## 四、桥接服务接口（App 用的）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/ping` | 探活，带桥接版本号 |
| GET | `/api/health` | 上游连通性 |
| GET | `/api/app/version` | 读 `releases/latest.json`，拼好下载地址、无 md5 时现算 |
| GET | `/apk/<file>` | 流式下发 APK（`application/vnd.android.package-archive`） |
| POST | `/api/login` | `{username,password}` → JWT |
| GET | `/api/books` | 账本列表 |
| POST | `/api/books/add` | 新建账本 |
| GET | `/api/types?bookId=` | 分类（按支出/收入/不计收支分组）+ 支付方式 |
| POST | `/api/types/update` | `{bookId,type,oldValue,value}` 批量改名/并入，返 `{count}` |
| GET | `/api/summary?bookId=&day=` | 今日 + 本月收支汇总 + 最近 8 笔 |
| GET | `/api/calendar?bookId=&month=` | 当月每日收支 |
| GET | `/api/stats?bookId=&month=` | 月度统计（分类/支付/每日/合计） |
| GET | `/api/flows?bookId=&startDay=&endDay=` | 区间流水 |
| POST | `/api/flows` / `/api/flows/update` / `/api/flows/delete` | 增 / 改 / 删流水 |
| POST | `/api/flows/page` | 分页流水 |
| POST | `/api/flows/invoice` | 小票上传（multipart，支持一次多文件） |
| POST | `/api/flows/invoice/delete` | 删单张小票（`{bookId,id,invoice}`） |
| GET | `/api/flows/invoice/show?invoice=` | 小票图片流代理 |
| POST | `/api/merge/auto` / `/api/merge/confirm` | 平账扫描 / 确认 |
| GET | `/api/backup?bookId=all\|<id>&withInvoice=1` | 打包备份（zip 附件下发，同时留服务器一份） |
| GET | `/api/backups` | 服务器备份列表 `{dir,items:[{file,size,createdAt}]}` |
| GET | `/api/backups/<file>` | 下载指定备份 |
| POST | `/api/restore?bookId=&skipDuplicate=1` | 恢复（body 为 zip 或 json 原始字节），返 `{flows,added,skipped,failed,invoices,errors}` |

除 `/api/ping`、`/api/health`、`/api/app/version`、`/apk/*`、`/api/login` 外都需要 `Authorization: <Cashbook JWT>`；桥接服务不保存任何密码。

## 五、验证情况

- 桥接服务：`test_bridge.py` 20 项端到端检查（登录、建账本、收支各记一笔、分类回读、多文件小票上传/删除、分页、今日/本月汇总、日历聚合、分类与支付方式统计、自动平账、确认平账、删流水），**20/20 通过**
- 备份恢复（HTTP 端到端）：备份 869 条流水 + 小票 → 恢复到临时账本 869 条 → 再次恢复 869 条全部跳过 → 清理临时账本与残留流水后生产库回到 869 条 / 2 个账本
- 分类同步：直接比对网站数据库与桥接返回，支出 5 个分类（商户消费、微信红包（单发）、微信红包（群红包）、扫二维码付款、转账）、收入 9 个分类，与真机界面一致
- App：Robolectric 界面冒烟测试 3 项 + Api 集成测试 1 项，**4/4 通过**
- 真机（OPPO Reno8 / PGBM10，Android 15）实测：
  - 备份到手机：落到 `Download/记账本备份/记账本备份-20270101-1131.zip`（1.3 MB），页面显示「上次备份 01-01 11:31 · 手机里现有 1 份」
  - 从手机备份恢复：选列表 → 确认框 → 恢复，桥接日志 `restore -> 1-s9NxUndg: flows=869 added=0 skipped=869 failed=0`
  - 离线记账：飞行模式记一笔 ¥9 → 顶部「手机里有 1 条还没上传」→ 恢复网络 20 秒内自动上传，桥接日志 `POST /api/flows`，网站今日支出变 ¥9（测试记录事后已删除，生产库回到 869 条）
  - 断网冷启动（v1.0.5/1.0.6）：飞行模式 + 强制停止后重开 App，直接进记账页、不要求登录，分类从本地缓存读出（5 个支出分类）；「我的」页显示「现在没网，账本列表要联网才能刷新（记账照常可以）」
  - 不计收支（v1.0.8）：记账页出现 支出 / 收入 / 不计收支 三个按钮，切到「不计收支」后分类自动变成该方向的「微信红包（单发）/ 转账」；真机记一笔 ¥1 保存成功 → 库里 `id=2637 flowType=不计收支 industryType=转账`，当日 `inSum/outSum` 仍为 0（不污染统计）；测试记录已删除，生产库回到 869 条

## 六、外网访问

内网直接用 `kx8808.asia:8092`（本机 DNS 已指向 192.168.31.173）。外网需要把 8092 放通（参考 8091）：DSM 反向代理或路由器端口映射到 `192.168.31.173:8092`，然后在 App 里把地址改成对应的域名/端口。桥接服务是 HTTP，走 HTTPS 需在前面加反代。

## 七、目录说明

```
cashbook-app/        安卓工程源码（Kotlin + 原生 View，无第三方 UI 库）
  app/src/main/java/com/doubao/cashbook/
    MainActivity.kt  登录页 + 底部四个 Tab + 拍照/相册多选 + 图片压缩 + 联网监听（触发离线补传）
    AddPage.kt       记账页（多张小票、分类长按管理、自定义待用名、离线暂存与待上传提示）
    FlowPage.kt      流水/日历页（编辑对话框内小票增删）
    StatsPage.kt     统计页
    MePage.kt        我的（账本、平账、离线待上传、备份恢复、地址、检查更新）
    BackupPage.kt    备份与恢复界面
    BackupFiles.kt   备份包写入/读取手机 Download 目录
    Offline.kt       离线暂存队列（PendingStore）+ 自动补传（OfflineSync）
    OfflineAuth.kt   离线登录凭据（只存加盐 SHA-256，不存明文密码）
    SecureStore.kt   记住密码（Android Keystore AES 加密），恢复网络时自动重新登录
    Api.kt           所有 HTTP 调用
    Updater.kt       应用内自更新（版本检查、下载进度、调起安装器）
    Charts.kt        折线图与占比条
    Prefs.kt / UiKit.kt
  release/cashbook-app.jks + keystore.properties   签名（口令同使用记录 App）
cashbook-bridge/     桥接服务（app.py 单文件，Python 3 标准库）
  compose.yaml / Dockerfile
  test_bridge.py     20 项接口自测脚本
  scripts/publish.ps1        发布新版 APK（上传、写 latest.json），口令/主机/密钥运行时传入
  scripts/deploy_bridge.ps1  上传 app.py 到 NAS 并重建容器，同样不含凭证
dist/                安装包与真机截图
```

重新打包 App：

```powershell
$env:JAVA_HOME="D:\tools\jdk-17"; $env:GRADLE_USER_HOME="D:\android-gradle"
cd cashbook-app
& "D:\tools\gradle-8.9\bin\gradle.bat" assembleRelease
```

改版本号：`app/build.gradle.kts` 里的 `versionCode` / `versionName`（App 界面底部也会显示当前版本，发布前确认三处一致：`build.gradle.kts`、`latest.json`、APK 文件名）。

## 八、GitHub 仓库与部署脚本

私有仓库：<https://github.com/zjm8808/cashbook>（分支 `main`）。

进仓库的只有源码：`cashbook-app/`（Kotlin 全部源文件、资源、图标、测试）、`cashbook-bridge/`（`app.py`、`Dockerfile`、`compose.yaml`、`test_bridge.py`、`scripts/`）、`README.md`、`.gitignore`。

刻意不进仓库：`cashbook-app/release/`（jks 与 keystore.properties 签名口令）、`dist/`、`*.apk`、`local.properties`、`jwt.txt`、含 sudo 口令与内网地址的原始运维脚本。

`cashbook-bridge/scripts/` 下是脱敏后的部署脚本，凭证运行时传入：

```powershell
# 发布新版 APK（先 assembleRelease，并改好 build.gradle.kts 的版本号）
cd cashbook-bridge\scripts
.\publish.ps1 -SudoPass '你的sudo口令' -Version 1.0.8 -VersionCode 9 -Notes "本次改动"

# 桥接服务改了 app.py 之后
.\deploy_bridge.ps1 -SudoPass '你的sudo口令'
```

可选参数都有默认值，换机器时覆盖即可：`-NasHost`（默认 192.168.31.173）、`-SshPort`（1022）、`-SshUser`（zjm）、`-SshKey`（默认 `%USERPROFILE%\.ssh\nas_kx8808`）、`-ReleasesDir`、`-RemoteDir`。

同步代码到 GitHub：

```powershell
git add -A
git commit -m "说明这次改了什么"
git push
```

注意：GitHub 账号必须在 2027-02-01 之前启用双因素认证，否则 `git push` 会被拒绝。
