# YuiBili Debug 构建说明

这份文档记录本项目在 Linux ARM64 容器里的 Debug 构建方案，目标是：换一台机器或换一个 AI Agent 时，照着本文就能从零把环境搭起来，并拿到和当前一致的构建速度。

约定：**开发期只打 Debug 包**，不构建 Release。

---

## 一、速查

```bash
cd ~/workspace                 # 项目根目录，下同

# 首次进入：启动常驻监听（默认离线，热增量 4~6 秒）
.build-env/debug.sh

# 依赖有变化、需要联网补齐时
.build-env/debug.sh --online

# 退出监听：在终端里按 ctrl+d
```

产物固定为：

```
app/build/outputs/apk/debug/app-debug.apk
```

包名 `com.yuilittle.bili.debug`，可与正式版 `com.yuilittle.bili` 同时安装。

---

## 二、环境基线

本机实际验证通过的组合：

| 项 | 值 |
| --- | --- |
| 系统 | Debian 13 (trixie) aarch64，PRoot 容器 |
| CPU / 内存 | 8 核 / 约 16 GB（容器内可见） |
| JDK | Temurin 17.0.21.1（`/root/android/jdk17`） |
| Gradle | 8.7，项目 wrapper 自带 |
| AGP / Kotlin | 8.6.0 / 2.0.21（见 `build.gradle.kts`） |
| compileSdk / buildTools | 34 / 34.0.0 |
| AAPT2 | ARM64 静态编译版 2.19-1764128685 |
| 项目路径 | `~/workspace` |

注意：项目要求 `buildToolsVersion = "34.0.0"`、`compileSdk = 34`，不要擅自升级 SDK 版本。

---

## 三、从零搭建

以下命令均在本机执行过并通过校验。下载走国内镜像，因为 `dl.google.com`、`corretto.aws` 在本网络下会连接超时。

### 1. 基础工具

```bash
export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install --no-install-recommends -y git ca-certificates curl unzip
```

### 2. JDK 17

```bash
mkdir -p /root/android/downloads /root/android/jdk17
cd /root/android/downloads

curl -fL -O https://mirrors.tuna.tsinghua.edu.cn/Adoptium/17/jdk/aarch64/linux/OpenJDK17U-jdk_aarch64_linux_hotspot_17.0.21.1_2.tar.gz
echo '1d808f4b558e9de63d8ba3ead21ffc8b9de204894eff3c19d52c1480aa17cc58  OpenJDK17U-jdk_aarch64_linux_hotspot_17.0.21.1_2.tar.gz' | sha256sum -c -

tar -xzf OpenJDK17U-jdk_aarch64_linux_hotspot_17.0.21.1_2.tar.gz --strip-components=1 -C /root/android/jdk17
/root/android/jdk17/bin/java -version   # 应输出 17.0.21.1
```

### 3. Android SDK 34 与 Build Tools 34.0.0

官方 `dl.google.com` 不可达，改用腾讯云镜像。该镜像单连接只有几十 KB/s，**用分段并行下载**；本机实测 12 并发。

```bash
cd /root/android/downloads
mkdir -p pieces

# 分段下载：每段 2 MiB，12 路并行
for file in platform-34-ext7_r03.zip build-tools_r34-linux.zip; do
  case "$file" in
    platform*) total=63180081 ;;
    *)         total=61224257 ;;
  esac
  start=0
  while [ "$start" -lt "$total" ]; do
    end=$((start+2097151)); [ "$end" -lt "$total" ] || end=$((total-1))
    printf '%s %09d %s\n' "$file" "$start" "$end"
    start=$((end+1))
  done
done | xargs -n3 -P12 sh -ec 'file=$1; start=$(expr "$2" + 0); part="pieces/$file.$2"; size=$(($3-start+1)); curl -fsSL --connect-timeout 15 --retry 2 -r "$start-$3" "https://mirrors.cloud.tencent.com/AndroidSDK/$file" -o "$part"; test "$(stat -c %s "$part")" = "$size"' _

# 合并并校验
cat platform-34-ext7_r03.zip  pieces/platform-34-ext7_r03.zip.*  > complete-platform.zip
cat build-tools_r34-linux.zip pieces/build-tools_r34-linux.zip.* > complete-build-tools.zip

echo '1f2e9478d6a7601425ceaa553311dc43191f103d  complete-platform.zip'    | sha1sum   -c -
echo 'e858c4b60069d0431051b225d384413b1643e1289b00a4825aed347f25bd510f  complete-build-tools.zip' | sha256sum -c -

# 解压到 SDK 目录
mkdir -p /root/android/sdk/platforms /root/android/sdk/build-tools
unzip -qn complete-platform.zip    -d /root/android/sdk/platforms
unzip -qn complete-build-tools.zip -d /root/android/sdk/build-tools
mv -n /root/android/sdk/build-tools/android-14 /root/android/sdk/build-tools/34.0.0
```

校验值来源：腾讯云镜像上的 `repository2-3.xml`（platform 为 sha1，build-tools 的 sha256 取自 Google 官方清单）。

### 4. ARM64 AAPT2

Google 官方的 `aapt2` 是 x86_64 的，在 aarch64 上跑不了，必须替换。

```bash
cd /root/android/downloads

# 通过 GitHub API 的 asset 接口下载（releases/download 直链在本网络会超时）
curl -fL --connect-timeout 12 --retry 2 -H 'Accept: application/octet-stream' \
  https://api.github.com/repos/lzhiyong/android-sdk-tools/releases/assets/208256234 -o arm64.zip

test "$(stat -c %s arm64.zip)" = 14401170   # 大小校验
unzip -tq arm64.zip                          # 完整性校验
unzip -jn arm64.zip 'build-tools/aapt2' -d /root/android/arm64
chmod u+x /root/android/arm64/aapt2
/root/android/arm64/aapt2 version            # 应输出版本号
```

该发布没有提供官方 checksum，因此用文件大小 + `unzip -t` 做完整性校验。

### 5. Gradle 发行包

项目 wrapper 已把 `distributionUrl` 指向华为云镜像，校验和写在 wrapper 配置里，正常情况下 `./gradlew` 会自己下载。

想跳过下载，可预置到 wrapper 缓存目录（目录名由 URL 的 MD5 决定，项目 URL 不变时固定为 `bjduk4ssnbt7bzq0l8cocpo9p`）：

```bash
cd /root/android/downloads
curl -fL -O https://mirrors.huaweicloud.com/gradle/gradle-8.7-bin.zip
echo '544c35d6bd849ae8a5ed0bcea39ba677dc40f49df7d1835561582da2009b961d  gradle-8.7-bin.zip' | sha256sum -c -

dist=/root/.gradle/wrapper/dists/gradle-8.7-bin/bjduk4ssnbt7bzq0l8cocpo9p
mkdir -p "$dist" && mv gradle-8.7-bin.zip "$dist"/
```

如果 wrapper 的 `distributionUrl` 被改过，目录名会变，此时删掉预置目录让 `./gradlew` 重新下载即可。

### 6. 项目源码

```bash
cd ~/workspace
git clone https://github.com/xiaoyuili/YuiBili .
```

网络受限时可用代理前缀取回完整历史，取回后核对提交号：

```bash
git -c http.version=HTTP/1.1 fetch https://gh-proxy.com/https://github.com/xiaoyuili/YuiBili \
  'refs/heads/main:refs/remotes/origin/main'
git switch -c main --track origin/main
```

克隆后**不要**覆盖已有目录里的 `.aicode/`（项目记忆）等本地文件。

### 7. SDK 路径

本机通过环境变量 `ANDROID_HOME` 指定 SDK，**没有创建 `local.properties`**（该文件已在 `.gitignore` 中）。构建脚本已经内置这些变量，无需手动 export。

---

## 四、构建入口

`.build-env/` 已在 `.gitignore` 里，属于本机文件，不进仓库。

### `.build-env/debug.sh`

```bash
#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
export JAVA_HOME=/root/android/jdk17
export ANDROID_HOME=/root/android/sdk
export GRADLE_USER_HOME=/root/.gradle

case "${1:---offline}" in
  --online) set -- ;;
  --offline) set -- --offline --init-script .build-env/debug-cache.gradle ;;
  *) echo 'Usage: .build-env/debug.sh [--online|--offline]' >&2; exit 2 ;;
esac

exec ./gradlew --daemon --continuous --console=plain "$@" \
  -Pandroid.builder.sdkDownload=false \
  -Pandroid.aapt2FromMavenOverride=/root/android/arm64/aapt2 :app:assembleDebug
```

### `.build-env/debug-cache.gradle`

```groovy
// 本机 PRoot 下，频繁归档 Kotlin 和 DEX 输出比直接增量编译更慢。
settingsEvaluated { settings ->
    settings.buildCache.local.push = false
}
```

### 关键参数说明

| 参数 | 作用 | 为什么需要 |
| --- | --- | --- |
| `--continuous` | 监听源码变化，自动重跑 | 改完代码不用手敲命令，常驻终端一直可用 |
| `--offline` | 不访问远程仓库 | 省掉每次构建的仓库探测；依赖已在本地缓存 |
| `--init-script ...` | 关闭 Gradle 任务缓存的**写入** | PRoot 下归档 Kotlin/DEX 输出很慢，实测每次多 3~4 秒 |
| `-Pandroid.aapt2FromMavenOverride` | 指向 ARM64 aapt2 | 官方 aapt2 是 x86_64，无法运行 |
| `-Pandroid.builder.sdkDownload=false` | 禁止 AGP 联网查询 SDK 清单 | 否则配置阶段会卡在 `RepoManager` 联网等几十秒到超时 |
| `--daemon` | 复用 Gradle 守护进程 | 避免每次冷启动 |

注意：`--offline` 下 `push=false` 只影响**写入**，读取既有缓存仍然有效（会显示 `FROM-CACHE`）。`--online` 时不加 init script，保持正常读写。

---

## 五、构建速度

本机实测数据，供换环境后对照：

| 场景 | 耗时 |
| --- | --- |
| 依赖已就绪，首次 `:app:assembleDebug` | 3 分 10 秒 |
| 重启监听后第一次改源码（Kotlin 守护进程冷启动） | 15 秒 |
| 热增量：改一个 Kotlin 文件并出 APK | 4~6 秒（实测 5、5、4、6、5） |
| 改回原代码，命中任务缓存 | 3 秒 |
| 无改动时的空构建 | 13~21 秒（PRoot 下启动开销为主） |

几点说明：

- 热增量那 4~6 秒里，Kotlin 增量编译本身约 1 秒，其余是 DEX 归档、APK 打包和守护进程通信。
- 全新环境第一次构建还要额外下载依赖，耗时取决于网络，本机未单独计时。
- Debug APK 每次构建的 sha256 都不同（打包时间戳），这是正常现象，不要拿它当构建一致性判据。

### 优化过程中的结论

| 尝试 | 结果 | 是否保留 |
| --- | --- | --- |
| 减少 Gradle 任务缓存写入（`push=false`） | 8 秒降到 4~6 秒 | 保留 |
| 关闭 `sdkDownload` | 消除配置阶段几十秒等待 | 保留 |
| 预置 Gradle 发行包 | 免去首次下载 | 保留 |
| `JAVA_TOOL_OPTIONS=-XX:TieredStopAtLevel=1` | 热增量反而变成 7 秒 | 舍弃 |
| 加大 `-Xmx` / 提高 `workers.max` | 未采用，本机内存够用，再加收益不明显且有被系统回收的风险 | 舍弃 |

`gradle.properties` 里的 Daemon、并行、配置缓存、Kotlin 增量等开关都是仓库自带配置，**不要改动**。

---

## 六、日常开发流程

1. 打开常驻终端，在项目根执行 `.build-env/debug.sh`，等出现 `Waiting for changes to input files...`。
2. 正常改代码，保存后自动重编译并出 APK。
3. 看结果时用终端输出筛选，例如过滤 `^BUILD|^33 |^e: `，只看结论和错误。
4. 装包用 `app/build/outputs/apk/debug/app-debug.apk`。

需要重启监听的情况：

- 改了 `gradle.properties`、`build.gradle.kts`、`settings.gradle.kts`；
- 新增依赖，需要联网拉包（先用 `--online` 起一次，补齐后再换回默认离线）；
- 监听被中断或终端被回收。

### 铁律

- **只打 Debug**，不要跑 `assembleRelease`、`lint`、单测来替代日常构建。
- **不要 clean**。增量构建和缓存是速度的来源，`clean` 会让下一次构建回到几分钟。
- 不要为了"重新开始"去删 `~/.gradle/caches`。
- 构建期间不要另开第二个 Gradle 构建，会和常驻监听抢守护进程。

---

## 七、验证产物

```bash
apk=app/build/outputs/apk/debug/app-debug.apk

# 包名、版本、是否 debuggable
/root/android/arm64/aapt2 dump badging "$apk" | grep -E '^package:|^application-debuggable|^application-label:'

# 签名
/root/android/jdk17/bin/java -jar /root/android/sdk/build-tools/34.0.0/lib/apksigner.jar \
  verify --verbose --print-certs "$apk"
```

期望结果：

| 项 | 期望值 |
| --- | --- |
| package | `com.yuilittle.bili.debug` |
| label | `YuiBili Debug` |
| debuggable | 存在 `application-debuggable` |
| v1 / v2 签名 | `true` |
| 证书 SHA-256 | `d0c06844d69aae77d16959646b85e97d945441407a87cb5c6bf0bd3f25dd7195` |

证书指纹与已发布的 v1.1.0 正式包一致：`app/build.gradle.kts` 里 debug 和 release 都指向仓库根目录的 `debug.keystore`。**不要更换签名配置**，否则老用户无法覆盖升级。签名文件在仓库里是公开的，属于已知风险，是否轮换由作者决定。

`apksigner verify` 会输出若干 `not protected by signature` 警告，这是 AGP 写入的元数据条目，Debug 包正常现象，可忽略。

---

## 八、排错

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| `git: not found` / `curl: not found` | 基础工具未装 | 回到第三节第 1 步 |
| `JAVA_HOME is not set` | 没通过脚本启动 | 用 `.build-env/debug.sh`，不要直接 `./gradlew` |
| `SDK location not found` | `ANDROID_HOME` 未生效 | 检查脚本里的 export，或确认 `/root/android/sdk` 存在 |
| 配置阶段长时间无输出、卡在 `RepoManager` / `RemoteRepoLoaderImpl` | AGP 在联网查 SDK 清单 | 确认带了 `-Pandroid.builder.sdkDownload=false` |
| `aapt2 ... syntax error` / 无法执行 | 用了 x86_64 版 aapt2 | 确认 `-Pandroid.aapt2FromMavenOverride` 指向 ARM64 版本，且已 `chmod u+x` |
| `WARNING: platform-tools package is not installed.` | 本机没装 platform-tools | 无害，构建不需要 adb，可忽略 |
| 离线构建报缺依赖 | 新增依赖但缓存里没有 | 用 `.build-env/debug.sh --online` 补齐，再换回默认 |
| 终端显示 `signal 9` 后退出 | 容器资源紧张被回收 | 关掉其它占用进程，重新启动监听 |
| Gradle 锁冲突 / 守护进程异常 | 上次构建未正常退出 | `./gradlew --stop` 后重启监听；实在不行再考虑清锁文件 |

`redirect-aapt2.init.gradle` 是原作者旧环境的方案，指向手机宿主路径，在本环境**不要使用**，AAPT2 统一用 `-Pandroid.aapt2FromMavenOverride` 覆盖。

---

## 九、换环境 / 换 Agent 时的操作清单

接手方按顺序执行：

1. 读本文第二节，确认系统架构是 aarch64、JDK 17、SDK 34、build-tools 34.0.0。
2. 按第三节搭环境，每一步都做校验（sha256 / sha1 / 文件大小），不要跳过校验直接解压。
3. 把 `.build-env/debug.sh` 和 `.build-env/debug-cache.gradle` 按第四节内容重建（这两个文件不进仓库，需要手动创建），并 `chmod u+x .build-env/debug.sh`。
4. 如果工具路径不同，只改脚本里的 `JAVA_HOME`、`ANDROID_HOME`、`GRADLE_USER_HOME` 和 aapt2 路径，**不要改 `gradle.properties` 和 `app/build.gradle.kts`**。
5. 先跑 `.build-env/debug.sh --online` 补齐依赖，成功后再用默认离线模式做日常构建。
6. 用第七节命令验证包名和签名。
7. 对照第五节耗时，若热增量明显慢于 4~6 秒，优先检查：是否误加了 `--offline` 之外的参数、是否被 `clean` 过、init script 是否生效、aapt2 是否还是 x86 版本。

给 Agent 的额外提醒：

- 构建必须复用同一个常驻终端，不要每次新开终端跑一次性 `./gradlew`，否则会重复付出守护进程启动开销。
- 判断构建结果看终端输出里的 `BUILD SUCCESSFUL` 和 `actionable tasks` 行，不要凭时间戳猜。
- 修改源码后要等自动构建成功再交付 APK；交付前确认 `git status` 里没有遗留的调试改动。
