# PDF 转 Word · Android 工程说明

> 完整可编译的 Android 工程。**出 APK 不需要在本机装任何软件**——推到 GitHub 上由云端编译（方式 A）。

---

## 一、怎么出 APK

### 方式 A：GitHub Actions 云端编译（推荐，零安装）

1. GitHub 新建一个仓库（Public 免费无限构建；Private 每月 2000 分钟，本项目一次约 3 分钟）
2. 把本工程的全部文件推到仓库根目录（网页上传 / GitHub Desktop / git 都行）
   - 仓库里应能看到 `gradlew`、`settings.gradle.kts`、`app/`、`.github/workflows/build-apk.yml`
   - 如果推成了 `Pdf2WordApp/gradlew` 这种多一层的结构，工作流也能自动识别
3. 打开仓库的 **Actions** 标签页，等 `Build APK` 跑完（绿勾）
4. 点进那次运行，页面底部 **Artifacts** → 下载 `pdf2word-debug-apk`（是个 zip，解开里面就是 `app-debug.apk`）
5. 传到手机点开安装（需允许「安装未知来源应用」）

工作流做四件事：装 JDK 17 → 装 Android SDK 34 + Build-Tools 34 → `assembleDebug` → 上传 APK。产物保留 90 天。

### 方式 B：Android Studio

1. Android Studio → `File` → `Open` → 选中本工程根目录（有 `settings.gradle.kts` 的那层）
2. 提示缺 SDK 组件时全部同意安装（Android 14 / API 34、Build-Tools 34.0.0、Platform-Tools）
3. 菜单 `Build` → `Build Bundle(s) / APK(s)` → `Build APK(s)`
4. 产物：`app/build/outputs/apk/debug/app-debug.apk`

### 方式 C：本机命令行

需要 JDK 17 + Android SDK（`platforms;android-34`、`build-tools;34.0.0`），并在根目录建 `local.properties`：

```properties
sdk.dir=C\:\\Android\\sdk
```

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 环境要求

| 项 | 版本 |
|---|---|
| JDK | 17 |
| compileSdk / targetSdk | 34 |
| minSdk | 26（Android 8.0） |
| Gradle | 8.7（wrapper 已内置） |
| AGP / Kotlin | 8.5.2 / 1.9.24 |
| 第三方依赖 | **零**，全部 Android Framework API |

---

## 二、它做了什么

**选择 PDF → 直接转换全部页面 → 生成 `.docx`。不选页、不选页码。**

每页处理链固定六步，顺序不可调：

```
渲染 DPI → 裁白边 → 等比缩放 → 判定页面类型 → 二分压缩 → 写入 OOXML
```

### 核心参数

| 参数 | 默认 | 可选 | 说明 |
|---|---|---|---|
| 渲染分辨率 | 300 DPI | 200 / 300 / 400 | A4 在 300DPI 下是 2480×3508 |
| 页面规格 | A4 纵向 | 固定 | 11906 × 16838 twips |
| 页边距 | 22 mm | 0 / 10 / 22 | 同时作用于 Word 页边距和图片可用区 |
| 单页体积上限 | 300 KB | 150 / 300 / 500 | 二分搜索 JPEG 质量逼近该值 |

### 压缩策略

1. 白色像素占比 > 86% → 纯文字页，JPEG 质量上限 **74**
2. 否则 → 图文页，质量上限 **90**
3. 在 `[26, 上限]` 区间二分，取「不超体积的最高质量」
4. 连质量 26 都超标 → 按 82% 逐级降采样，最多 4 轮

### Word 文档结构（纯手写 OOXML）

```
[Content_Types].xml
_rels/.rels
word/_rels/document.xml.rels
word/document.xml
word/media/image1.jpeg …
```

- 每页一个段落，`<w:jc w:val="center"/>` 居中
- 第 2 页起加 `<w:pageBreakBefore/>`，保证一页一张、不出空白页
- 段落标记字号压到 4pt（`w:sz w:val="8"`），防止行高把图片挤到下一页
- 图片尺寸用 EMU 等比换算（1mm = 36000 EMU），`noChangeAspect="1"` 锁死比例

---

## 三、工程结构

```
app/src/main/java/com/pdf2word/app/
├─ MainActivity.kt          单流程界面 + SAF 文件选择 + 线程调度
├─ core/
│  ├─ PdfSource.kt          PdfRenderer 封装（单页串行、复用 fd）
│  ├─ PagePipeline.kt       裁白边 / 等比缩放 / 页面判定 / 二分压缩
│  ├─ DocxBuilder.kt        手写 OOXML，流式写 zip
│  └─ Converter.kt          转换主流程，逐页释放位图
└─ ui/ChipRow.kt            分段选择器 + 设置行
.github/workflows/build-apk.yml   云端编译出 APK
```

---

## 四、首次运行请验证这 4 件事

1. **选一个纯文字 PDF（10 页左右）**，转换后逐页翻——不应出现空白页、错位、跨页断裂
2. **选一个横版页面**（PPT 导出的 PDF），确认方向没有被打成纵向
3. **看文件体积**：纯文字页 120–250 KB，图文页 250–300 KB
4. **打印一张**：100% 比例下正文字号应与原 PDF 打印稿基本一致

---

## 五、已知限制（先说清楚）

### 1. 输出的是「图片版 Word」，文字不能选中编辑

PDF 是绘图指令不是文档结构，要还原成可编辑段落等于做一次版面理解。当前做法保证**版式 100% 不走样**，代价是文字不可编辑、不可搜索。要可编辑就得接 OCR，那是另一个量级的工程。

### 2. 体积随页数线性增长

20 页纯文字约 3–5 MB，100 页约 15–25 MB。要更小就把「单页上限」调到 150 KB。

### 3. 内存峰值约一张 A4/300DPI

单页 ARGB 位图 2480×3508 ≈ 34.8 MB，已开 `largeHeap`。400 DPI 下 61.8 MB，低端机可能吃力——这是默认 300 DPI 的原因。

### 4. 加密 PDF 打不开

PdfRenderer 不支持密码保护文件，会提示「无法打开这个 PDF」。

### 5. 商标风险

图标是「P + 网球」的自创构型，但法网（Roland Garros）是注册商标。**上架时应用名、副标题、商店关键词里不要出现「法网 / 罗兰加洛斯 / Roland Garros」**。

### 6. debug 包不能上架

`assembleDebug` 用自动生成的 debug 密钥签名，只能自己装。上架需生成自己的 keystore 并构建 release：

```bash
keytool -genkeypair -v -keystore release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias pdf2word
```

同一份 App 后续更新必须用同一个 keystore。

---

## 六、交付物

| 文件 | 说明 |
|---|---|
| `Pdf2WordApp.zip` | 完整工程（含云端构建配置） |
| `PDF转Word_输出样例.docx` | 用同一套 OOXML 逻辑生成的样例，先看效果再编译 |
| `App界面预览.html` | 界面预览 |
| `法网P图标_全套.zip` | SVG 源 + 48→1024 PNG + 自适应前景 |

---

## 七、下一步

先在云端编一次 → 装到手机上跑三个测试 PDF → 确认版式没问题 → 再决定要不要加 OCR 分支。

编译报错就把 Actions 日志里 `FAILURE:` 附近那几行发我。
