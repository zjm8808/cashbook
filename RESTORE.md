# 换机器 / 重装恢复清单

这份文件回答一个问题：**GitHub 仓库里到底有什么，重装时还缺什么。**

## 一、仓库里有什么

| 内容 | 说明 |
| --- | --- |
| `cashbook-bridge/` | 桥接服务全量源码（`app.py` + `Dockerfile` + `compose.yaml` + `test_bridge.py`），`docker compose up -d --build` 即可重建 |
| `cashbook-bridge/scripts/` | 脱敏后的发布/部署脚本（口令与主机由命令行传入） |
| `cashbook-app/` | 安卓 App 全量源码（Kotlin 18 个文件、布局与资源、启动图标、两个测试） |
| `README.md` | 功能、接口、真机验证记录 |
| `RESTORE.md` | 本文件 |

仓库是**源码级完整**：桥接能直接跑起来，App 能重新编译出来。

## 二、仓库里没有（必须自己另存）

1. **release 签名**：`cashbook-app/release/cashbook-app.jks` 与 `keystore.properties`（`storePassword` / `keyAlias=usagetracker` / `keyPassword`）——故意不进仓库，泄露等于任何人都能冒名发布更新。
2. **编译好的安装包**：`dist/记账本-v*.apk`、`latest.json`（服务器上 `releases/` 还有一份）。
3. **`cashbook-app/local.properties`**：本机 SDK 路径（`sdk.dir=D:\\android-sdk`）。
4. **含 sudo 口令的内网运维脚本**：仓库里只有 `scripts/` 下的脱敏版。
5. **Cashbook 本体与数据**：容器 `cashbook4`（:9090）+ `cashbook_db`（PostgreSQL），数据在 `/volume1/docker/cashbook/data`。这部分不属于本仓库，单独备份。
6. **Gradle wrapper** 没进仓库，需要自备 Gradle 8.9。

> **签名丢了会怎样**：用新签名打出的包不能覆盖安装，手机必须先卸载旧版——本机的登录 token、离线登录凭据、待上传队列会丢，服务器上的账本数据不受影响。所以 jks 和那三个口令务必单独留一份（U 盘 / 网盘 / 密码管理器）。

## 三、重建桥接（约 3 分钟）

```bash
# 群晖 SSH（1022 端口），先确认 Cashbook 已在跑：http://<NAS-IP>:9090
cd /volume1/docker
git clone https://github.com/zjm8808/cashbook.git      # 私有仓，需要 PAT 或已授权的 gh
cd cashbook/cashbook-bridge
# 改 compose.yaml 三处：CB_URL（Cashbook 地址）、PUBLIC_BASE（手机访问用的域名）、releases 挂载路径
sudo mkdir -p /volume1/docker/cashbook-bridge/releases
sudo /usr/local/bin/docker compose up -d --build
curl -s http://127.0.0.1:8092/api/ping
# 期望：{"c":200,"d":{"bridge":"cashbook-bridge","version":"1.3.0",...}}
```

`releases/` 里放 APK 与 `latest.json`，App 的「检查更新」就是从这儿拿。

## 四、重建 App（约 10 分钟）

1. 装 JDK 17、Android SDK（platform 34、build-tools）、Gradle 8.9。
2. 在 `cashbook-app/` 下建 `local.properties`：`sdk.dir=D:\\android-sdk`。
3. 把备份的 `cashbook-app.jks` 放回 `cashbook-app/release/`，同目录写 `keystore.properties`：

   ```properties
   storeFile=cashbook-app.jks
   storePassword=你的口令
   keyAlias=usagetracker
   keyPassword=你的口令
   ```

   没有旧签名就重新 `keytool -genkeypair` 生成，但要接受"不能覆盖升级"。
4. 改版本号：`app/build.gradle.kts` 的 `versionCode` / `versionName`（发布前三处要一致：这里、`latest.json`、APK 文件名）。
5. 打包：

   ```powershell
   $env:JAVA_HOME="D:\tools\jdk-17"; $env:GRADLE_USER_HOME="D:\android-gradle"; $env:ANDROID_HOME="D:\android-sdk"
   cd cashbook-app
   & "D:\tools\gradle-8.9\bin\gradle.bat" assembleRelease
   ```

6. 发布到群晖（同时写 `latest.json`）：

   ```powershell
   cd cashbook-bridge\scripts
   .\publish.ps1 -SudoPass '你的sudo口令' -Version 1.0.9 -VersionCode 10 -Notes "本次改动"
   ```

## 五、手机端恢复顺序

1. 装 APK → 登录（Cashbook 前台账号，例如 `313d`，不是后台 admin）→ 账本与分类自动从服务器拿。
2. 要历史小票与流水：「我的 → 备份恢复」，选服务器备份或手机 `Download/记账本备份/` 里的 zip。
3. 想要断网也能进、恢复网络自动登录：**必须在线成功登录一次**（写入离线凭据 + Keystore 加密的密码），之后才有「本机已记住登录」。

## 六、重建后验证

- `GET /api/ping` 返回 version 正确；
- 记账页三个方向分类数量与网站一致（支出 5、收入 9、不计收支 2）；
- 在线记一笔 → 网站立刻可见；飞行模式记一笔 → 关飞行模式后自动上传；
- 「我的」页版本号与 `latest.json` 一致。
