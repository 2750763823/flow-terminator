# 流量终结者 · FlowTerminator

安卓多线程下载器。纯 Java + 系统控件，零第三方依赖，不依赖 Gradle（自带 `build.sh` 直接调用 aapt2 / javac / d8 / apksigner）。

- 分段 Range 下载 + 断点续传，单任务最多 64 线程
- 任务列表：进度、速度、暂停 / 继续 / 删除、拖拽排序
- 网盘链接解析成直链：123 云盘（内置）、蓝奏云（内置）、阿里 / 夸克 / 百度（需登录态或自建解析服务）
- 仅 Wi-Fi 下载、完成后自动安装、自定义通知卡片
- 浏览本机文件、下载历史、关于页（检查更新）

## 构建

需要 JDK 17、Android SDK（build-tools 34、platforms/android-34）、apktool 之外的纯命令行工具链：

```bash
cd mtdl
bash build.sh                       # 产物 build/DLTerminator-<日期>-<时间>.apk
VCODE=31 VNAME=2.1 bash build.sh    # 指定版本号与版本名
```

签名用 `/root/keys/mtdl.jks`（可用环境变量 `KS` / `KSPASS` / `ALIAS` 覆盖），**换钥匙会导致覆盖安装失败**。

## 发版（GitHub Releases）

App 的「检查更新」读的是 `releases/latest`，所以发版就是这个仓库的 Release：

```bash
cd mtdl
VCODE=31 VNAME=2.1 bash build.sh
cp build/DLTerminator-*.apk /tmp/FlowTerminator-2.1.apk
gh release create v2.1 /tmp/FlowTerminator-2.1.apk \
  --repo 2750763823/flow-terminator \
  --title "流量终结者 2.1" --notes "这一版改了什么"
```

规则：

- **tag 必须跟 `VNAME` 一致**：`VNAME=2.1` ↔ `v2.1`，App 是按 tag 里的版本号比大小的
- **asset 必须是 `.apk`**，App 取第一个 apk 资源当下载地址
- 只保留最新的 Release，旧的建议删掉（否则 `latest` 若不是最新会误判）：

```bash
gh release delete v2.0 --repo 2750763823/flow-terminator --yes --cleanup-tag
```

- 换版本要改的地方：`VCODE`（每次 +1，否则装不上）、`VNAME`、`AboutActivity` 里的更新日志

## 检查更新的多源兜底

App 侧顺序（`Updater.java`）：

1. `https://api.github.com/repos/{repo}/releases` 直连
2. `https://gh-proxy.com/` + 同上地址
3. `https://ghfast.top/` + 同上地址
4. 静态清单 `https://cdn.jsdelivr.net/gh/{repo}@main/update.json`（再退 `fastly.jsdelivr.net`）

拿到版本信息后还会对下载地址逐一探活（`Range: bytes=0-0`，2xx 即用）：
release 资产直链 → 各镜像前缀拼接 → `dist/` 里的仓库副本（jsDelivr / gitmirror）。

## 发一版（含清单）

```bash
cd mtdl
VCODE=40 VNAME=2.2 bash build.sh
cp build/DLTerminator-*.apk /tmp/FlowTerminator-2.2.apk
cp /tmp/FlowTerminator-2.2.apk dist/FlowTerminator-2.2.apk
gh release create v2.2 /tmp/FlowTerminator-2.2.apk -R 2750763823/flow-terminator \
  --title "流量终结者 2.2" --notes "这里写的内容 = App 里的更新日志"
```

然后更新仓库根的 `update.json`（version / date / notes / apk.size / apk.urls），
并把 `dist/FlowTerminator-<ver>.apk` 一起提交，jsDelivr 那条兜底才有效。
