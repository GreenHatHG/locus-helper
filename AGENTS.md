# 主体流程

```
选择一个或多个文件
        ↓
解析 KMZ / KML / GPX
        ↓
提取所有地理对象
        ↓
建立统一内部数据模型
        ↓
识别 Track / Route / Point
        ↓
根据原始结构和名称建立关联
        ↓
展示路线及其关联地点
        ↓
用户筛选、调整和确认
        ↓
自动生成路线分组
        ↓
生成独立 GPX / KML / KMZ
        ↓
交给 Locus Map
        ↓
导入并检查结果
```

# 当前进度（2026-12-29）

5. **需求变更（2026-12-29 第三～五轮）**：目标结构定稿为共用父文件夹 + 每路线一个子文件夹 + 固定点子文件夹——轨迹 GPX 在 `<父文件夹>/<路线名>/`，点 GPX 在 `<父文件夹>/<路线名>/路点/`（`POINTS_DIR = "路点"`；先前的「顶层 路线名/ + 路线名/路线名/」、平铺、并排三版都已废弃）。`GroupExporter.export` 新增 `parentFolder` 参数（默认 `DEFAULT_PARENT_FOLDER = "南宁红房子"`，后续 UI 输入）。自动化服务无改动（`targetFolderPath` 通用，支持任意层级）。

1. **「导入选择器找不到文件夹」根因修复**：根因不是选择器找不到，而是目标文件夹从未被创建——`LIB_PREP` 只在任务启动时创建第一个文件的 target 路径，后续文件（如点文件夹 `路线名/路线名`）直接交给 picker，必然 Missing。新增 `createQueue`：任务启动时把 `targetFolders` 去重后除第一个外的所有路径入队；`stepLibPrep` 的**两个完成点**（路径全部走完、或叶子行可见）都要先排空队列再 `beginImport`（第一版只改了前者，单层 target 走 isLeaf 短路跳过了点文件夹，10:47 回归复现后已修）。
2. **`PICK_TARGET` 健壮性**（同批未提交改动）：Missing 先重发导入 intent 1 次（渲染 lag 兜底）；picker 无 scrollable 节点时等 25 tick 再判 Missing；crumb chip 按 up 按钮所在行分带，长中文文件夹名不再被误判成 folder 行；picker 行 2.5 秒重点击防抖。
3. **需求变更（2026-12-29 两轮）**：① 去掉「轨迹文件」子文件夹，轨迹 GPX 直接放在路线名文件夹下，点文件夹 `路线名/路线名` 不变（`GroupExporter` target 改为 `[路线名]`）。② 合并语义升级：多条轨迹合并为**一个轨迹对象**（名字 = 路线名，原轨迹保留为 trkseg），不再用 `-1`/`-2` 后缀——用户要求导入后 Locus 里只有一个轨迹。
   预创建曾有三个回归：单层 target 走 isLeaf 短路跳过队列（10:47）；队列排空后 `targetPath` 停在最后创建的路径，导致文件 1 进了点文件夹、点和轨迹混在一起（10:57）；长文件夹名（>20 字 CJK）让 picker 面包屑条只显示最后一级芯片，`crumbs` 永远达不到两级 goal，叶子级导航死循环 Missing（11:19，天雹组）——叶子级改用「点击叶子行后行从列表消失即到达」（`pendingLeafName`），不依赖 crumbs。前两个已修：两个完成点都排空队列 + `beginFirstImport()` 恢复 `targetPath = targetFolders[gpxIndex]`。
4. 状态：编译 + 全部 JUnit 通过；APK 已重建。模拟器多文件 e2e **未重跑**（脚本已在 `bbfe64f` 删除），安装新 APK 后需手动验证：两文件导入 → 建出 `路线名/` + `路线名/路线名/` → 两文件分别落对。

# 当前进度（2026-12-28 晚）

2026-12-28 晚新增（commits `abf7806`..`78aa5ff`，33 个 JUnit 全过）：

1. **小修复**（`abf7806`）：0 objects 文件不再进导入队列（`FileStatus.Empty`）；新一轮文件选择时清理 cacheDir 旧 `import-*.gpx`。
2. **KML 解析器**（`18da7fc`）：`data/parser/KmlParser.kt`。Point→Waypoint、LineString→Route（Classifier 可重分类）、gx:Track→Track（when/coord 配对）、MultiGeometry 拆分并 warning；Folder 嵌套存入 IR 新字段 `GeoObject.folderPath`（最外层在前）。注意 KML 坐标是 lon,lat[,alt]（与 GPX 相反）；`<name>` 出现在 Placemark 之后也能正确归路径。
3. **KMZ 解析**（`f51106b`）：`KmzParser` 解压后把每个内嵌 .kml 交给 KmlParser；非 KML 资源计数进 warning；preparer 改为按字节读入并按扩展名分发 .gpx/.kml/.kmz。
4. **多文件 e2e 回归**（`d413d83` + `4e2f0c3`）：`scripts/emulator_multi_file_test.py` 全自动跑通 pm clear → Locus 首启 → SAF 多选（长按 + DocumentsUI 的 `action_menu_select` 确认，不是 OPEN）→ 3/3 解析 → 无障碍导入三文件，两轮全绿（55s/74s）。修复关键 bug：**GpxExporter 输出 n0: 前缀元素会被 Locus 4.37.1.1 拒收**（"no importable content"），改为无命名空间标签 + 字面 xmlns 属性。服务加 opt-in 测试钩子 `Settings.Global locus_helper_auto_confirm`（默认关，生产仍停在手动确认）；PICK_TARGET/START 加防卡死恢复（超时重发导入 intent / 重启 Locus）。
5. **Classifier**（`958e26d`）：`data/classifier/Classifier.kt`。归属优先级：KML Folder 层级（同文件夹点入组、纯点文件夹上滚到最近含线祖先）→ GPX 结构（每个 trk/rte 独立组）→ 同文件内名称匹配；距离不用；未归属进 unassignedPoints。Folder 语义仅对非 GPX 源生效。
6. **分组导出器**（`78aa5ff`）：`data/export/GroupExporter.kt`。每组独立 GPX（trk/rte/wpt、trkseg 保留）+ 未分配点单独文件；文件名非法字符清洗、重名加 ` (n)` 后缀；每个输出重新解析并校验对象数（§8）。

踩坑记录见 `docs/ai-context/handovers/20261228-kml-kmz-classifier-exporter-e2e.md`、`docs/ai-context/handovers/20261229-target-folder-precreate-no-tracks-dir.md`。待办：UI 接入 Classifier/GroupExporter（筛选、调整归属、确认分组）；KMZ 资源引用未解析（仅计数）；e2e 的冲突对话框（同名内容）路径未覆盖。遗留：手动「导入」确认仍由用户点击（auto-confirm 钩子仅回归用）。

# 当前进度（2026-12-28）

2026-12-28 新增：

1. **SAF 多文件选择 + Compose UI**（单元 ①，提交 `01a02eb`）：`MainActivity` 重写为 Material3 Compose，`OpenMultipleDocuments` 多选文件并显示名称/大小。SAF 选择的文件尚未接入导入流程（数据源仍是内置 TEST_GPX，单元 ③ 接入）。
2a. **GPX 解析器 + 统一 IR 模型**（单元 ②，提交 `c61e7f2`）：`data/model/GeoModels.kt`（GeoPoint / GeoObject=Waypoint\|Route\|Track / TrackSegment / GeoFile 含 warnings）+ `data/parser/GpxParser.kt`（XmlPullParser，GPX 1.0/1.1，保留 trkseg 分段，未知元素进 warnings 不丢数据，坐标错误抛带行号的 ParseException）。8 个 JUnit 测试全过。踩坑：XmlPullParser 用 `name`（不是 DOM 的 `localName`）；`<gpx>` 的顶层子元素在 depth 2 不是 1；JVM 单测需要 `xmlpull` + `kxml2` 依赖（Android 自带但普通 JVM 没有）。
3. **工具链迁移到最新稳定版**（提交 `bdd0a54`）：Gradle 9.9.4、AGP 9.5.3（内置 Kotlin，`kotlin.android` 插件与 `kotlinOptions` 已删）、Kotlin 2.5.0、compileSdk 37.1（Compose ui 1.13.1 的硬要求）、targetSdk 37、minSdk 26 不变、Compose BOM 2026.12.00、activity-compose 1.13.1。注意：最新 BOM/activity 的版本要求会随工具链变动，升级前先查 AAR 元数据。
4. **沙箱环境**：`~/.android` 与 `$ANDROID_HOME` 已开放读写，旧 workaround（keystore 覆盖、`ANDROID_AVD_HOME`、SDK 符号链接克隆）已全部删除（提交 `079334b`）；platform 37.0/37.1 已装入原 SDK；新建测试 AVD `locus-test-api33`（1080x2400/420dpi，avdmanager 创建，已在 config 中固定 `hw.cpu.arch=arm64`）；Locus 测试基线用 `~/test/Locus4.37.1.1_纠偏_search_ported.apk`（用户指定）。
5. **自动化回归通过**（emulator-5554）：SAF 多选、创建场景（18-24 秒，1 轨迹 + 2 航点）、复用场景（10.3 秒，零重复创建）。注意：同名内容重复导入会触发 Locus 原生 IGNORE/SKIP/OVERWRITE 冲突对话框（需手动处理）；My Library 父文件夹是展开渲染，删除选中行可能连父文件夹一起删。
6. **数据链路打通：SAF → 解析 → 导出 → 无障碍导入**（单元 ③）：新增 `data/export/GpxExporter.kt`（IR → GPX 1.1，XmlSerializer，wpt/rte/trk+trkseg，保留 ele/time/name/desc）和 `data/GpxImportPreparer.kt`（SAF Uri → GpxParser → 导出 `cacheDir/import-*.gpx`，单文件 try/catch，失败不影响其他文件）。`MainActivity` 逐个显示解析结果（`N objects, M warnings` / `FAILED: 原因`），只把解析成功的文件交给无障碍流程（路径用 `\n` 拼接存 prefs 键 `gpx_paths`）。`LocusAutomationService` 新增 `WAIT_IMPORT` 状态：导入对话框消失稳定 3 秒后自动发下一个文件，文件夹只建一次，每个文件独立 120 秒预算（进入 WAIT_IMPORT 时重置 `startedAt`）。内置 TEST_GPX 已删除。新增 GpxExporter 往返单测（共 9 个 JUnit 全过），独立验证器 17 项对抗输入检查通过；多文件端到端模拟器回归尚未跑。踩坑：compileSdk 37.1 的 android.jar 上 `putStringArrayList`/`getStringArrayList` 编译不解析，改用 `joinToString("\n")` + `split('\n')`；导出器用 `XmlPullParserFactory.newSerializer()` 而非 `android.util.Xml`（JVM 单测可用）。

## 无障碍流程阶段（2026-12-25 ~ 12-27）

当前状态：`AccessibilityService` 全流程（地图 → 主菜单 → 我的库 → 创建/复用父文件夹与路线文件夹 → Locus API 导入 → 选择文件夹 → 停在手动「导入」确认）在 4 种分辨率上端到端通过，中文和英文 UI 均已验证：

- 1080x2400/420dpi、720x1280/300dpi（2026-12-26）。
- 1440x3200/560dpi、480x800/240dpi（2026-12-27，全新 AVD，验证耗时 25-33 秒/次）。

本次修复的 bug（详见 `docs/ai-context/handovers/20261225-locus-accessibility-import.md`）：

1. 英文 UI 标签匹配：Material 按钮渲染为大写（`ADD`/`SELECT`/`START`），表单标题为 `Add new folder`，字段标签为 `Icon & name`。`matchesLabel` 改为忽略大小写，并补充标签列表。
2. 小屏 FAB 检测：480x800 上 FAB 顶边比 `bottom - 20%` 阈值高 20px 导致永不命中，改用 `centerY`。
3. IME 冻结：对话框→表单切换期间重复点击「新建文件夹」行，gesture fallback 落到表单名称字段，输入法抢占窗口焦点导致流程静默卡死 76 秒。修复：3 秒重点击防抖 + `step()` 检测 `inputmethod` 包占用焦点时按 BACK 关闭输入法。
4. 冗余点击优化：创建文件夹时若只读的「上级文件夹」字段已预填目标父文件夹（`根文件夹` 或上级名称），跳过「点字段 → 打开选择器 → 确认」三步，每次创建节省 3 次点击。

测试工具：`scripts/emulator_resolution_test.py`（分辨率回归驱动）。注意：流程运行中禁止 `uiautomator dump`（会导致服务重绑并重置状态机）；每次 `adb install -r` 后必须重新启用无障碍服务。

2026-12-27（晚）收尾：复用路径（文件夹已存在）回归已通过（480x800，21.5 秒，零重复创建）；新增 scroll-and-search——`stepLibPrep` 创建前先向下翻页搜索（phase 0 已实测，up 后回到列表顶部），再向上翻页兜底（phase 1，当前 Locus 恢复行为下不可达，纯防御）；导入选择器 `driveBrowserToward` 返回 Missing 前也翻页搜索。列表末尾检测用可见行签名对比，不信任 `ACTION_SCROLL_FORWARD` 返回值。实测：目标在折叠下方时翻 4 页找到，25.6 秒完成，无重复。详见 `docs/ai-context/handovers/20261225-locus-accessibility-import.md`。

待办：整体仍处于 PoC 阶段。P0 中 SAF 多文件选择（单元 ①）、GPX 解析器 + IR（单元 ②）、数据链路打通（单元 ③，代码与单测完成，模拟器多文件端到端待跑）已完成；下一步：KML/KMZ 解析、路线识别与分类器、分组导出器。遗留：cacheDir 里 `import-*.gpx` 不清理；0 objects 的 GPX 仍会进导入队列。

Locus API PoC 结果：`ActionFiles.importFileLocus(...)` 可以打开导入确认流程，但公开 API 没有创建 Library 文件夹或指定目标文件夹的参数。中文 Locus 4.37.1.1 模拟器测试确认：可以创建 `LocusHelperTest`，在导入页面选择它，并导入一个包含一条轨迹和两个地点的 GPX。该测试先使用 ADB 点击完成，现在由可选的 `AccessibilityService` 实现。

# 具体功能

## 1. 文件导入

支持从 Android 文件系统选择一个或多个地理数据文件。

- 支持格式：KMZ、KML、GPX。
- 使用 Android Storage Access Framework 选择文件。
- 支持一次选择多个文件。
- 保留原始文件，不直接修改或覆盖。
- 支持 ZIP/KMZ 解压及内部文件识别。
- 显示文件名称、大小、包含的数据类型。
- 解析失败时显示具体错误，不影响其他文件的处理。

## 2. 地理数据解析

解析输入文件中的所有地理数据，并转换成统一的内部数据模型。

### GPX

- `wpt`：独立地点标记。
- `rte`：路线及其路线点。
- `trk`：轨迹。
- `trkseg`：轨迹段，保留在所属轨迹中。
- `trkpt`：轨迹坐标点，不作为独立地点处理。

### KML

- `Placemark`：地理对象。
- `Point`：地点标记。
- `LineString`：线状路线或轨迹。
- `gx:Track`：带时间信息的轨迹。
- `MultiGeometry`：组合几何对象。
- `Folder`：原始文件夹结构。
- `Document`：文档结构。

### KMZ

- 解压 KMZ 文件。
- 识别主 KML 文件及其他 KML 文件。
- 解析内部图片、图标等资源引用。
- 保留 KML 内部的 Folder 嵌套关系。
- 避免重复解析同一地理对象。

## 3. 路线识别与数据分类

将解析得到的地理对象分类为：

- Track：轨迹。
- Route：规划路线。
- Point：独立地点。
- Waypoint：与路线或轨迹关联的路线点。
- Other：无法识别或不需要处理的对象。

注意区分轨迹采样点与独立地点标记，不能把所有坐标点都转换为 Point。

### 路线与地点关联

优先按照以下顺序识别归属关系：

1. 原始 KML Folder 层级。
2. GPX 内部的 Route / Track 结构。
3. 文件名称、路线名称及地点名称。
4. 人工指定归属关系。

空间距离只作为辅助判断，不能仅根据最近距离自动分配地点。

对于无法确定归属的地点，统一放入「未分配地点」，等待人工处理。

## 4. 路线筛选与人工确认

展示解析结果，允许用户选择需要导入的路线。

每条路线显示：

- 路线名称。
- 数据来源文件。
- 路线类型（Track / Route）。
- 距离。
- 起点和终点。
- 关联地点数量。
- 关联地点列表。
- 原始文件夹路径。

提供以下操作：

- 全选 / 取消全选。
- 单独选择或排除某条路线。
- 修改路线名称。
- 修改路线对应的地点归属。
- 将地点移动到其他路线。
- 删除不需要的路线。
- 删除不需要的地点。
- 查看未分配地点。
- 预览路线与地点的关联关系。

支持一次选择多条路线，并为每条路线自动建立独立的数据分组。

## 5. 自动分组

用户选择需要导入的路线后，自动创建对应的文件夹结构。

例如（2026-12-29 第五轮需求改定版，以实现为准）：

```
南宁红房子/                            ← 父文件夹（本次任务所有路线共用；名字先固定，后续 UI 输入）
├── 北线/
│   ├── 北线.gpx          ← 该路线全部轨迹合并成一个 GPX、一个轨迹对象「北线」（原各轨迹保留为 trkseg，不加 -1/-2 后缀）
│   └── 路点/             ← 固定名字的点子文件夹（`GroupExporter.POINTS_DIR`）
│       └── 北线 (n).gpx  ← 该路线全部点合并成一个 GPX
└── 南线/
    └── …                 ← 另一条路线：同理
```

要求：

- 一个路线对应一个独立分组；所有路线共用一个父文件夹，父文件夹名当前固定（`GroupExporter.DEFAULT_PARENT_FOLDER`），后续由 UI 输入（§4 用户自定义改名一并补）。
- 该路线的全部轨迹合并在一个 GPX 里，直接放在路线名文件夹下（不建「轨迹文件」子文件夹），且合并为**一个轨迹对象**（名字 = 路线名）：多条轨迹各自保留为 trkseg，不融合点序列；单条轨迹直接用源文件里的轨迹名。
- 该路线的点 GPX 放在路线文件夹下的固定名字子文件夹 `路点/` 里（`GroupExporter.POINTS_DIR`，2026-12-29 第五轮定稿）；点文件名与轨迹文件同名时靠 ` (n)` 后缀区分。
- 不同路线的地点不能混合。
- 没有「未分配地点」：名称匹配不上的点自动分给最近轨迹，全部进点文件夹。
- 支持自定义父文件夹名称。
- 路线名称重复时自动处理命名冲突（文件名加 ` (n)` 后缀）。

## 6. 数据导出

根据用户确认的分组结果生成适合 Locus Map 导入的文件。

### 输出规则

每条路线的轨迹合成为一个 GPX 文件，地点合成为一个 GPX 文件（两者相互独立，见 §5）。

GPX 输出：

- 轨迹使用 `trk`。
- 规划路线使用 `rte`。
- 独立地点使用 `wpt`。
- 保留坐标、高度、名称、描述及时间等原始信息。
- 保留轨迹的多个 `trkseg`。

KML 输出：

- 轨迹使用 `LineString` 或 `gx:Track`。
- 地点使用 `Point Placemark`。
- 保留名称、描述及相关属性。
- 保留必要的坐标和时间信息。

KMZ 输出：

- 将 KML 和引用的资源打包。
- 保留内部图片、图标等资源。
- 保证 KML 内部资源引用有效。

### 输出目录

每个输出文件平铺在同一个导出目录，Locus 里的目标文件夹结构（最多三级）由每个文件的目标路径（`targetFolderPath`）描述，见 §5：

```
导出目录/
├── 北线.gpx          → 南宁红房子/北线（轨迹）
└── 北线 (2).gpx      → 南宁红房子/北线/路点（点）
```

同时支持生成 ZIP 文件，内部保留每条路线的独立文件。

注意：输出目录结构不代表 Locus 会自动创建对应的 Library 文件夹。

## 7. Locus Map 集成

优先使用官方 Locus API 实现数据传递。使用 Android `AccessibilityService` 自动完成 Locus UI 中的文件夹创建和目标文件夹选择。

无障碍自动流程步骤（中文 Locus 4.37.1.1）：

1. 打开 `我的库`。
2. 依次复用或创建本次任务所有文件的完整目标文件夹路径（`createQueue` 预创建，含点子文件夹 `<路线名>/<路线名>`）。
3. 使用 Locus API 逐个发送 GPX。
4. 在 `选择文件夹` 页面导航到当前文件的目标文件夹。
5. 停在 Locus 的最终 `导入` 确认页面；用户确认后自动发下一个文件。

要求：

- 用户必须在系统设置中启用 Locus Helper 的无障碍服务。
- 已存在的同名文件夹应复用，不能重复创建。
- 找不到预期页面或控件时停止，不使用盲目坐标点击。
- 保留 Locus 原生最终导入确认。
- 不直接修改 Locus 的内部数据库。
- API 或无障碍流程失败时，保留官方文件导入降级方案。

无障碍流程依赖 Locus 的页面结构和可见文字。它不是官方 Locus 集成，Locus 更新后可能需要调整。首版支持中文和英文文字回退。

如果无障碍服务未启用或自动流程失败：

1. 生成每条路线独立的 GPX/KML/KMZ 文件。
2. 通过 Android Intent 或 Locus API 交给 Locus。
3. 用户在 Locus 导入界面选择目标文件夹。
4. 保留 Locus 原生导入确认流程。

不要写入 Locus 私有数据库，也不要依赖未公开的 Intent extra。

## 8. 数据完整性与异常处理

- 不修改原始文件。
- 不丢失轨迹高度信息。
- 不丢失轨迹时间信息。
- 不将轨迹采样点误识别为独立地点。
- 不随意合并多个轨迹段。
- 不随意丢弃无法识别的数据。
- 导出前检查坐标有效性。
- 检查路线与地点的关联关系。
- 检查输出文件是否能够重新解析。
- 支持取消处理和异常恢复。
- 文件解析失败时保留其他已成功解析的数据。

## 9. 本地处理与历史记录

- 所有解析、分类和导出操作默认在本地完成。
- 不依赖网络服务。
- 保存最近处理的文件记录。
- 保存用户手动调整的路线与地点归属关系。
- 支持重新打开之前的整理任务。
- 不需要长期保存原始地理数据的副本。

# 流程技术实现

| 功能 | 实现方式 |
| --- | --- |
| 选择文件 | Android Storage Access Framework |
| 多文件选择 | ACTION_OPEN_DOCUMENT + EXTRA_ALLOW_MULTIPLE |
| 解析 KMZ | Kotlin + ZIP API |
| 解析 KML | XmlPullParser |
| 解析 GPX | XmlPullParser |
| 统一数据模型 | Kotlin Data Classes |
| 识别轨迹 | GPX trk/rte、KML LineString/gx:Track |
| 识别地点 | GPX wpt、KML Point |
| 保留原始结构 | Folder / Document 层级模型 |
| 归属判断 | 原始层级 + 名称匹配 + 人工确认 |
| 路线筛选 | ViewModel + StateFlow |
| 自动分组 | 独立分类组件 |
| 文件导出 | XmlSerializer |
| KMZ 打包 | Java ZIP API |
| 文件完整性验证 | 重新解析 + 数据校验 |
| 传递给 Locus | Locus API / Android Intent |
| 创建 Library 文件夹 | AccessibilityService 自动操作 Locus UI；官方 API 不支持 |
| 选择导入目标文件夹 | AccessibilityService 自动操作 `选择文件夹` 页面 |
| 无障碍失败降级 | Android Intent / Locus API + Locus 原生界面 |

# Android 方面技术

| 领域 | 选择 |
| --- | --- |
| 语言 | Kotlin |
| UI | Jetpack Compose |
| UI 规范 | Material 3 |
| 页面状态 | ViewModel + StateFlow |
| 页面导航 | Navigation Compose |
| 文件访问 | SAF + AndroidX Activity Result |
| 业务架构 | UI Layer + Data Layer |
| 数据流 | Kotlin Coroutines + Flow |
| 依赖注入 | Hilt（也可以先手动注入） |
| XML 解析 | XmlPullParser |
| XML 序列化 | XmlSerializer |
| ZIP | Java ZIP API |
| 文件处理 | 独立 Kotlin/JVM 模块 |
| 测试 | JUnit + Robolectric + Compose UI Test |

暂时不增加 Domain Layer。

Repository 负责文件访问和数据持久化，解析器、数据模型、分类器和导出器作为独立组件。

分类逻辑不直接写在 ViewModel 中。

# 具体实现

以 Now in Android (`Users/jooooody/Projects/nowinandroid`) 作为主要 Android 架构模板，以 Organic Maps (`Users/jooooody/Projects/organicmaps`) 作为地理数据处理和系统集成的参考。

参考原则：

- Now in Android：借鉴 Compose UI、ViewModel、StateFlow、Repository、导航及测试组织方式。
- Organic Maps：借鉴地理数据模型、坐标处理、KML 解析及地理对象分类思路。不引入 Organic Maps 的 C++ 核心架构、JNI 桥接及大型项目模块体系。只借鉴与本项目直接相关的地理数据处理实现。

- Locus API：作为与 Locus Map 通信的官方接口。

不照搬大型项目的完整模块划分和复杂架构，优先保持小型、独立、可测试。

## 核心架构约束

### 统一中间数据模型（IR）

所有输入文件必须先解析为统一的内部数据模型（Intermediate Representation）。

- Parser 只负责解析原始文件，不直接生成输出文件。
- Classifier 只负责识别地理对象及建立关联关系。
- Exporter 只负责将统一数据模型转换为 GPX/KML/KMZ。
- UI 不直接处理 XML 和 ZIP。
- Locus 集成层不直接依赖原始文件解析逻辑。

Parser、Classifier、Exporter 之间通过统一数据模型交互。

这样可以保证输入格式、分类规则和输出格式相互独立。

# 开发优先级

## 前置技术验证（正式开发前必须完成）

### Locus API PoC

在大量开发 UI 和文件处理功能之前，先独立验证 Locus API 的实际能力。

验证以下操作：

1. 创建父级 Library 文件夹。
2. 创建子文件夹。
3. 向指定文件夹导入 Track。
4. 向指定文件夹导入 Point。
5. 确认 Track 和 Point 能正确归属于同一分组。
6. 确认导入后轨迹的高度信息完整。
7. 确认 Locus 的海拔动态着色功能正常。

### 验证结果与降级方案

- 如果 API 支持完整操作：实现自动创建文件夹和导入。
- 如果 API 只支持数据导入：通过 Locus 原生界面完成文件夹创建。
- 如果 API 不适合使用：采用 GPX/KML 独立文件 + Android Intent 的方式。

PoC 必须形成明确的验证结果，并据此确定最终集成架构。

不能在未验证的情况下假设 Locus API 支持文件夹管理。

## P0：核心功能

1. SAF 文件选择。
2. KMZ/KML/GPX 解析。
3. 统一地理数据模型。
4. 轨迹与地点识别。
5. 原始结构保留。
6. 人工调整路线和地点归属。
7. 独立分组导出 GPX/KML。
8. 验证 Locus 导入效果。

## P1：自动化

1. 自动识别路线与地点的关联关系。
2. 多文件批量处理。
3. 自动命名和创建分组。
4. KMZ 资源处理。
5. 通过 Locus API 自动导入。

## P2：体验优化

1. 路线地图预览。
2. 路线距离、爬升等统计。
3. 历史任务管理。
4. 批量修改和撤销。
5. 更完善的错误诊断。