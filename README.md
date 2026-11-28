# Mp4Packer（双层加密伪装打包器）

把选中的文件 / 文件夹，**每个条目各自独立**打包成一个 `.mp4` 文件。
两层结构 + 密码加密，外观是普通 mp4，实际是加密压缩包。

> 本工程不需要电脑。推送到 GitHub 后，由 GitHub Actions 自动编译出 `app-debug.apk`，
> 在手机上直接下载安装即可。

---

## 一、打包规则（与原 shell 脚本一致）

选中 N 个条目 → 输出 N 个独立的 `.mp4`（不是合并成一个）。

单条目流程：

1. 生成 64 字节随机文件 `random.bin`
2. **第一层**：zip4j 传统加密（`ZIP_STANDARD`，与 `zip -P` 兼容）压缩成 `layer1.zip`
   - 先放入 `random.bin`（根目录）
   - 普通文件：不带父目录，直接放压缩包根目录（等价 `zip -j`）
   - 文件夹：保留文件夹名作为根，递归包含（等价 `zip -r`）
   - 完成后重命名为 `layer1.bin`
3. **第二层**：zip4j 无密码、不压缩（`STORE`），把 `layer1.bin` 包成 `<名称>.zip`
4. 移动到输出目录，改名为 `<名称>.mp4`

### 输出命名

| 条目类型 | 输出名 |
|---|---|
| 文件夹 `holiday` | `holiday.mp4` |
| 文件 `movie.mkv` | `movie.mp4` |
| 文件 `.hidden` / 无后缀 | 保持原名 → `.hidden.mp4` |
| 同名已存在 | 自动追加 `_1`、`_2` |

非法字符 `\ / : * ? " < > |` 会被替换成 `_`。

---

## 二、用手机推送并编译（零基础步骤）

### 1. 在 GitHub 建仓库

1. 手机浏览器打开 <https://github.com>，登录
2. 右上角 `+` → `New repository`
3. 名称填 `Mp4Packer`，**Private 或 Public 都行**，不要勾选任何初始化文件
4. 点 `Create repository`

### 2. 上传本工程所有文件

推荐用 GitHub 网页版（无需 Git 命令）：

1. 进入刚建的仓库，点 `uploading an existing file`
2. 把 `Mp4Packer` 文件夹里的**全部内容**上传，注意目录结构必须保持：
   ```
   .github/workflows/build.yml
   build.gradle.kts
   settings.gradle.kts
   gradle.properties
   .gitignore
   app/build.gradle.kts
   app/proguard-rules.pro
   app/src/main/AndroidManifest.xml
   app/src/main/java/com/aaudio/mp4packer/*.kt
   app/src/main/res/...
   ```
3. 点 `Commit changes`

> 手机上批量上传文件夹比较麻烦，也可以用 **Termux** 的 `git` 命令推送，
> 或使用 GitHub 官方 App / 第三方 Git 客户端。

### 3. 等待自动编译

- 推送后自动触发，进入仓库的 **Actions** 标签页
- 点进最新一次 `Build Debug APK` 运行记录
- 状态变成绿色 ✅ 即编译成功（首次约 3–6 分钟）

### 4. 下载 APK

在运行记录页面底部 **Artifacts** 区域，下载 `app-debug-apk`（一个 zip），
解压后得到 `app-debug.apk`，在手机上安装即可。

也可手动触发：**Actions → Build Debug APK → Run workflow**。

---

## 三、关于编译方式（重要说明）

本工程**不包含 `gradlew` 脚本和 `gradle-wrapper.jar`**（二进制文件不适合手工文本创建）。

因此 Actions 工作流采用：

- `gradle/actions/setup-gradle@v3` 提供 **Gradle 8.9**
- 直接执行 `gradle assembleDebug --no-daemon`

也就是说 **CI 不依赖 wrapper**，同样能稳定编译。
`gradle/wrapper/gradle-wrapper.properties` 仅为本地/IDE 打开时参考，CI 不使用。

---

## 四、版本组合

| 项 | 版本 |
|---|---|
| Gradle | 8.9 |
| Android Gradle Plugin | 8.7.3 |
| Kotlin | 2.0.21 |
| JDK | 17 (temurin) |
| compileSdk / targetSdk | 35 |
| minSdk | 26（Android 8.0+） |
| zip4j | 2.11.5 |

---

## 五、App 使用说明

1. 首次打开会提示**授予「所有文件访问权限」**，点「去授权」→ 在系统设置里打开开关
2. 点 **添加文件** / **添加文件夹**，可多选
3. 输入密码（默认 `123456`，请自行修改）
4. 点 **开始打包**
5. 完成后点 **打开输出目录** 查看结果

### 输出位置

```
/storage/emulated/0/aaudio/yasuojiami/           ← 最终 .mp4
/storage/emulated/0/aaudio/yasuojiami/temp/      ← 临时目录（自动清理）
```

---

## 六、如何还原内容

`.mp4` 其实是 zip 包，去掉伪装后按两层解压：

```bash
# 1. 改回 zip 并解出第一层（无密码）
mv output.mp4 output.zip
unzip output.zip          # 得到 layer1.bin

# 2. 改名并用密码解出真实内容
mv layer1.bin layer1.zip
unzip -P 你的密码 layer1.zip
```

用电脑 7-Zip / WinRAR 也可以，输入密码解压 `layer1.bin` 即可。

---

## 七、工程结构

```
Mp4Packer/
├── .github/workflows/build.yml     GitHub Actions 自动编译
├── build.gradle.kts                根构建脚本
├── settings.gradle.kts
├── gradle.properties
├── .gitignore
├── README.md
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/aaudio/mp4packer/
        │   ├── MainActivity.kt      界面交互、权限、选择、调度
        │   ├── PackEngine.kt        两层加密打包核心
        │   ├── PackItem.kt          条目模型与命名规则
        │   └── SelectionAdapter.kt  已选列表适配器
        └── res/
            ├── layout/activity_main.xml, item_selection.xml
            ├── values/strings.xml, colors.xml, themes.xml, styles.xml
            ├── drawable/           图标前景/背景
            └── mipmap-anydpi*/     启动图标
```

---

## 八、已知注意事项

- **大文件耗时较长**：加密压缩是重 IO 操作，已放到后台线程，界面不会卡死；请保持 App 在前台。
- **存储空间**：临时区会同时存在中间文件，建议预留约为源体积 2 倍的空闲空间。
- **忘记密码无法恢复**：`ZIP_STANDARD` 加密没有后门。
- 本工程为 `debug` 签名包，适合自用；如需发布请自行配置签名。
