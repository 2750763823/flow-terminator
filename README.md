# 流量终结者 · FlowTerminator

> 安卓多线程下载器：分段拉、断点续、64 线程打满带宽；顺手把网盘分享链接解析成直链。

纯 Java + 系统控件，**零第三方依赖**，**不依赖 Gradle** —— 自带 `build.sh` 直接调 `aapt2 / javac / d8 / zipalign / apksigner`，在一台 Android 手机上的 Ubuntu 环境里就能出包。

![platform](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC97)
![java](https://img.shields.io/badge/Java-17-FF7A45)
![deps](https://img.shields.io/badge/dependencies-0-4DA3FF)
![size](https://img.shields.io/badge/APK-321%20KB-8A94A6)

**最新版本：v2.1** · [下载 APK](https://github.com/2750763823/flow-terminator/releases/latest) · [更新日志](https://github.com/2750763823/flow-terminator/releases)

---

## 它解决什么

安卓上自带的下载器基本是单线程，大文件慢、断了要重来；第三方下载器又常常塞满广告和推送。

这个 App 只做三件事：**把带宽吃满**、**断了能接着下**、**链接丢进去就能下**。没有账号、没有云同步、没有埋点，数据全在本机。

---

## 功能

### 下载引擎

| 能力 | 说明 |
|---|---|
| 分段 Range 下载 | `HEAD` 探测 `Accept-Ranges`，按字节区间切分片并发拉取 |
| 断点续传 | 分片状态落盘，重启后从已下载位置继续 |
| 最多 64 线程 / 任务 | 默认 64，可按任务调；线程数受源站与链路限制，不是越多越快 |
| 智能单流回退 | 源站不支持 Range 时自动退化为单连接整段下载 |
| 变更检测 | 续传前重探长度与 `ETag`，文件变了就清零分片重来，不会拼出坏包 |
| 失败重试 | 每片独立重试 6 次，超时 / 断连不拖垮整个任务 |
| 空间预检 | 启动前 `StatFs` 检查剩余空间，不够直接拒绝并给出所需 / 可用字节 |
| 并发任务 | 线程池按「同时任务数」调度，排队任务显示为「等待中」 |

### 任务管理

- 列表实时显示 **进度 / 速度 / 剩余时间 / 来源 / 线程数**
- 暂停、继续、删除、**长按拖拽排序**
- 详情页看 **每个分片** 的完成情况（1..N 条进度）
- 状态筛选（全部 / 下载中 / 已暂停 / 已完成）
- 前台服务 + `PARTIAL_WAKE_LOCK`，锁屏不断流；空闲自动停服

### 网盘链接解析

把分享链接粘进来，自动换成可直连的地址再交给引擎（`Resolver.java`，零依赖手写协议）：

| 网盘 | 状态 |
|---|---|
| 123 云盘 | ✅ 内置：`share-key` 网关 → 文件列表 → 直链，含提取码，多镜像域名轮询 |
| 蓝奏云 | ✅ 内置：分享页 → iframe 跟进 → `ajaxm.php` 取直链 |
| 夸克 / UC | ⚙️ 需填 Cookie，走官方分享接口换 `stoken` → 直链 |
| 百度网盘 | ⚙️ 需填 BDUSS，从分享页 `yunData` 换 `dlink` |
| 阿里云盘 | ⚠️ 匿名分享接口已关闭，需自建解析服务 |
| 迅雷 / 天翼 / 115 / 移动云 / 微云 / 联通 | 💬 给出具体提示，指向设置页 |

解析结果会把 `Referer` / `Cookie` 一并带给引擎，防盗链也不会 403。

### 其他

- **仅 Wi-Fi 下载**：非 Wi-Fi 时任务自动转「等待 Wi-Fi」，连上即继续
- **完成后自动安装**：APK 走 `FileProvider` + `ACTION_VIEW` 拉起系统安装器
- **自定义通知**：进度卡片显示速度 / 名称，完成卡片一键打开
- **浏览页**：按修改时间列出下载目录，点开 / 长按删除
- **记录页**：`history.json` 保留 300 条，按「今天 / 昨天 / 日期」分组
- **关于页**：通用 Android 版本信息（版本号、包名、签名指纹、SDK、安装时间、包大小）+ 自动更新的更新日志 + 检查更新

---

## 界面

设计在工作台的画布上完成，深色玻璃质感：主色 `#CC4520`，底色 `#0E1116`，状态条 / 筛选 chips / 底部四个 tab（下载 · 浏览 · 记录 · 我的）。启动页是渐变「流量够么」+ 进度线，可跳过。

图标为「黑洞 GB 量程版」：环是流量量表（金橙烧到爆红），洞心是 `GB`；带自适应图标与单色层，通知栏用白色描边版。

---

## 技术栈

- **语言**：Java 17，无 Kotlin、无 AndroidX、无 OkHttp / Gson
- **最低版本**：Android 8.0（API 26），目标 API 34
- **界面**：原生 `Activity` + 系统控件，`ListView` + `BaseAdapter`
- **网络**：`HttpURLConnection` + `Range` 头；解析层手写 `JSONObject`
- **存储**：`SharedPreferences`（设置）+ 文件（`tasks.json` / `history.json`）
- **构建**：`aapt2` → `javac` → `d8` → `zipalign` → `apksigner`

### 代码结构

```
mtdl/
├── build.sh                     # 一条命令出包（支持 VCODE / VNAME）
├── app/src/main/
│   ├── AndroidManifest.xml
│   ├── java/cn/paperfly/mtdl/
│   │   ├── SplashActivity.java   # 启动页（渐变 logo + 跳过）
│   │   ├── MainActivity.java     # 四页容器：下载 / 浏览 / 记录 / 我的
│   │   ├── TaskDetailActivity.java
│   │   ├── SettingsActivity.java
│   │   ├── AboutActivity.java    # 版本信息 + 更新日志 + 检查更新
│   │   ├── DownloadService.java  # 前台服务、队列、通知
│   │   ├── DownloadEngine.java   # 分段下载 / 续传 / 限速 / 重试
│   │   ├── Resolver.java         # 网盘解析（123 / 蓝奏 / 夸克 / 百度 / 服务）
│   │   ├── Updater.java          # 检查更新（多源兜底）
│   │   ├── Task.java · TaskStore.java · TaskAdapter.java
│   │   ├── HistoryStore.java · Prefs.java · SimpleFileProvider.java · Util.java
│   │   └── BuildInfo.java        # 构建时生成
│   └── res/                      # 布局 / 动画 / mipmap 图标
```

**16 个 Java 类、3887 行代码**，APK **321 KB**（328,747 字节）。

---

## 下载与安装

1. 打开发布页 → 下载 `FlowTerminator-x.y.apk`
2. 安装时允许「未知来源」
3. 首次打开按提示选下载目录（默认 App 私有目录，也可建在 `Download/`）

> 升级覆盖安装必须用**同一个签名**，否则会报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。本仓库所有 Release 都用同一把 key。

---

## 构建

需要 JDK 17、Android SDK（build-tools 34、platforms/android-34）：

```bash
cd mtdl
bash build.sh                        # 产物 build/DLTerminator-<日期>-<时间>.apk
VCODE=40 VNAME=2.2 bash build.sh     # 指定 versionCode / versionName
```

签名默认读 `/root/keys/mtdl.jks`，可用环境变量 `KS` / `KSPASS` / `ALIAS` 覆盖。

---

## 发版

App 的「检查更新」读的是本仓库的 Release，所以发版 = 建 Release：

```bash
cd mtdl
VCODE=40 VNAME=2.2 bash build.sh
cp build/DLTerminator-*.apk /tmp/FlowTerminator-2.2.apk
cp /tmp/FlowTerminator-2.2.apk dist/FlowTerminator-2.2.apk
gh release create v2.2 /tmp/FlowTerminator-2.2.apk -R 2750763823/flow-terminator \
  --title "流量终结者 2.2" --notes "这里写的内容 = App 里显示的更新日志"
```

规则与注意事项：

- **tag 必须跟 `VNAME` 一致**（`VNAME=2.2` ↔ `v2.2`），App 按 tag 里的版本号比大小
- **`VCODE` 每次 +1**，否则覆盖安装会被系统拒
- **asset 用纯英文名**（`gh` 传中文名会乱码），且必须是 `.apk`
- 发完顺手更新仓库根 `update.json` 与 `dist/` 副本，jsDelivr 那条兜底才有效
- 旧的 Release 建议删掉：`gh release delete v2.1 -R … --yes --cleanup-tag`

---

## 检查更新的多源兜底

`Updater.java` 的顺序（任何一步不通自动跳下一步）：

1. `https://api.github.com/repos/{repo}/releases` 直连
2. `https://gh-proxy.com/` + 同上地址
3. `https://ghfast.top/` + 同上地址
4. 静态清单 `https://cdn.jsdelivr.net/gh/{repo}@main/update.json`（再退 `fastly.jsdelivr.net`）

拿到版本信息后，还会对每个下载地址**逐一探活**（`Range: bytes=0-0`，2xx 即用）：Release 资产直链 → 各镜像前缀拼接 → `dist/` 里的仓库副本（jsDelivr / gitmirror）。

---

## 常见问题

**为什么只有 321 KB？**
没有 AndroidX、没有图片资源（图标是运行时绘制的 mipmap + XML drawable）、只有一个 `classes.dex`。

**线程越多越快吗？**
不是。线程数只解决「单连接被限速」的问题。实测同一链路 16 连接已打满（约 6–7 MB/s），32/64 通常只有源站限流后的副作用。

**为什么点安装没反应？**
部分 ROM（HyperOS / 鸿蒙）会限制后台拉起安装器，保持 App 在前台再点一次，或到「设置 → 特殊权限 → 安装未知应用」里放行。

**会收集数据吗？**
不会。没有统计、没有崩溃上报、没有账号体系；`tasks.json` / `history.json` 都在本机应用目录。

---

## 许可

[MIT](LICENSE) © 2026 禁止焦虑
