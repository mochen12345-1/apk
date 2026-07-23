# 极速浏览器（VIA风格）UI 完整清单

> 用于 AI 视觉优化参考的浏览器 UI 元素位置与功能总览
> 版本：v5.7 | 包名：com.viaimgdloader57 | 主题：深色

---

## 目录

1. [主浏览器界面（MainActivity）](#1-主浏览器界面mainactivity)
2. [看图模式（ImageModeActivity）](#2-看图模式imagemodeactivity)
3. [下载管理（DownloadActivity）](#3-下载管理downloadactivity)
4. [视频播放器（VideoPlayerActivity）](#4-视频播放器videoplayeractivity)
5. [弹窗/对话框 UI](#5-弹窗对话框-ui)
6. [图标与颜色体系](#6-图标与颜色体系)

---

## 1. 主浏览器界面（MainActivity）

### 整体布局结构

```
┌──────────────────────────────────────────┐
│  顶栏 (topBar) — 48dp                    │
├──────────────────────────────────────────┤
│  页面加载进度条 (pageProgress) — 3dp     │
├──────────────────────────────────────────┤
│                                          │
│       WebView 区域（权重1，占满剩余空间） │
│       包含：                              │
│       - WebView 网页                     │
│       - 首页 (homePage)                  │
│       - 全屏视频容器 (fullscreenContainer)│
│       - 图片查看器 (imageViewer)          │
│       - 视频下载进度条 (videoProgress)    │
│                                          │
├──────────────────────────────────────────┤
│  下载进度条 (progressLayout) — 32dp     │
├──────────────────────────────────────────┤
│  底栏 (bottomBar) — 48dp                 │
└──────────────────────────────────────────┘
```

### 1.1 顶栏（topBar）— 顶部 48dp

| 元素 ID | 类型 | 图标/文字 | 位置 | 功能 |
|---------|------|-----------|------|------|
| `urlInput` | `EditText` | 占位提示: "输入网址..." | 顶栏左侧，弹性宽度 | URL 输入框，支持网址或搜索关键词 |
| `btnGo` | `ImageButton` | 🔍 搜索图标 | 顶栏右侧第1个 | 打开/导航到输入的 URL |
| `btnRefresh` | `ImageButton` | 🔄 刷新图标 | 顶栏右侧第2个 | 刷新当前页面 |
| `tvTitle` | `TextView` | — | 顶栏内（`GONE`） | 标题文本（当前未使用） |

- **背景色**: #1A1A2E | **高度**: 48dp | **图标色调**: #7C8DFF
- **输入框背景**: `@drawable/url_input_bg`（圆角深色背景）

### 1.2 页面加载进度条（pageProgress）— 顶栏下方 3dp

| 元素 ID | 类型 | 位置 | 功能 |
|---------|------|------|------|
| `pageProgress` | `ProgressBar` (horizontal) | 顶栏正下方，全宽 | 显示 WebView 页面加载进度，加载时显示，完成后淡出 |

- **进度颜色**: #7C8DFF | **背景色**: #1E1E3A

### 1.3 WebView 区域（核心内容区）

| 元素 ID | 类型 | 位置 | 功能 |
|---------|------|------|------|
| `webView` | `WebView` | 全屏内容区域 | 核心网页浏览器，支持 JS、DOM 存储、缩放控制 |
| `homePage` | `FrameLayout` | 覆盖 WebView 区域 | 首页/起始页，显示 URL 输入框 |
| `homeUrlInput` | `EditText` | 首页中央 | 首页大 URL 输入框，提示 "输入网址或搜索..." |
| `fullscreenContainer` | `FrameLayout` | WebView 区域顶层 | 全屏视频容器（HTML5 视频全屏时覆盖） |
| `fullscreenVideoLayout` | `FrameLayout`（动态创建） | fullscreenContainer 内 | 全屏视频播放视图 |
| `btnVideoDownload` | `Button` | 全屏视频右上角 | ⬇ 下载视频按钮（全屏时显示） |
| `imageViewer` | `FrameLayout` | WebView 区域顶层 | 图片全屏预览（黑色背景） |
| `ivFullImage` | `ImageView` | imageViewer 内 | 全屏显示大图 |
| `btnSaveViewedImage` | `Button` | 图片查看器底部中央 | "保存图片" — 保存当前预览的图片 |
| `btnCloseViewer` | `Button` | 图片查看器右上角 | "✕" — 关闭图片查看器 |
| `viewerProgress` | `ProgressBar` | 图片查看器中央 | 加载中指示器 |
| `btnSaveImage` | `Button`（动态创建） | WebView 底部中央 | "下载图片" — 浮动按钮，浏览图片 URL 时显示 |

**关键行为**:
- **长按图片**: 弹出菜单「保存图片 / 看图模式」
- **点击网页图片**: 通过 JS 注入 `injectImageClickHandler` 实现全屏预览
- **视频自动检测**: JS 注入自动拦截视频 URL，支持 m3u8/mp4/ts/flv 等格式

### 1.4 视频下载进度条（videoProgressOverlay）— WebView 底部

| 元素 ID | 类型 | 位置 | 功能 |
|---------|------|------|------|
| `videoProgressOverlay` | `LinearLayout` | WebView 区域底部 | 视频下载进度浮层 |
| `tvVideoLabel` | `TextView` | 进度条左侧 | 文字 "视频下载" |
| `videoProgress` | `ProgressBar` (horizontal) | 中间 | 视频下载进度条 |
| `tvVideoProgress` | `TextView` | 进度条右侧 | 百分比文字 "0%" |

- **背景色**: #E61A1A2E（半透明）

### 1.5 下载进度条（progressLayout）— WebView 下方 32dp

| 元素 ID | 类型 | 位置 | 功能 |
|---------|------|------|------|
| `progressLayout` | `LinearLayout` | 底栏上方，全宽 | 批量图片下载进度容器 |
| `downloadProgress` | `ProgressBar` (horizontal) | 进度条容器内 | 图片批量下载进度条 |
| `tvProgress` | `TextView` | 进度条右侧 | 文字 "0/0" 表示完成数/总数 |

- **背景色**: #1E1E3A

### 1.6 底栏（bottomBar）— 底部 48dp（6个导航项）

| # | 元素 ID | 类型 | 图标/文字 | 位置（等分6份） | 功能 |
|---|---------|------|-----------|----------------|------|
| 1 | `btnHome` | `ImageButton` | 🏠 主页图标 (`ic_home`) | 第1个 | 返回首页 |
| 2 | `btnDownloadMgr` | `ImageButton` | 📁 文件夹图标 (`ic_folder`) | 第2个 | 打开下载管理 |
| 3 | `btnTab` | `ImageButton` | 🔲 网格图标 (`ic_tab_grid`) | 第3个 | 打开标签页管理 |
| 4 | `btnGallery` | `ImageButton` | 📄 标签图标 (`ic_tab`) | 第4个 | 打开看图模式（图片画廊） |
| 5 | `btnBookmark` | `Button` | ☆ / ★ | 第5个 | 添加/取消书签 |
| 6 | `btnBottomSettings` | `Button` | ⚙ | 第6个 | 打开设置菜单 |

- **背景色**: #1A1A2E | **高度**: 48dp | **图标色调**: #7C8DFF
- 第3项 `btnTab` 右上角有 `tvBadge` 角标（16dp 小红点），显示已下载图片数

---

## 2. 看图模式（ImageModeActivity）

### 整体布局结构

```
┌──────────────────────────────────────────┐
│  Tab 栏 (tabLayout) — 44dp               │
│  [全部]  [大图]  [小图]                    │
├──────────────────────────────────────────┤
│  组信息 (tvGroupInfo) — 28dp             │
│  "共 N 张  第 X/Y 组"                    │
├──────────────────────────────────────────┤
│                                          │
│    RecyclerView 图片网格（弹性填充）       │
│    3列网格，每项含勾选框、大小/类型角标    │
│                                          │
├──────────────────────────────────────────┤
│  底栏 (bottomBar) — 48dp                 │
│  [◀ 上一组] [已选 N 张] [下载选中] [下一组 ▶]│
└──────────────────────────────────────────┘
```

### 2.1 顶部 Tab 栏

| 元素 ID | 类型 | 文字 | 功能 |
|---------|------|------|------|
| `tabLayout` | `LinearLayout` | — | Tab 容器（"只看大图"模式时隐藏） |
| `tabAll` | `TextView` | "全部" | 显示所有图片（激活色 #7C8DFF，非激活 #B0B0B0） |
| `tabBig` | `TextView` | "大图" | 仅显示大图（阈值 ≥ 400px 默认） |
| `tabSmall` | `TextView` | "小图" | 仅显示小图 |

### 2.2 组信息栏

| 元素 ID | 类型 | 文字示例 | 功能 |
|---------|------|---------|------|
| `tvGroupInfo` | `TextView` | "共 36 张  第 1/4 组" | 显示总张数和当前分组位置 |

### 2.3 图片网格 RecyclerView

| 元素 ID | 类型 | 配置 | 功能 |
|---------|------|------|------|
| `recyclerView` | `RecyclerView` | GridLayoutManager, 3列 | 显示图片缩略图网格 |

**每项（item_image_grid.xml）包含**:

| 元素 ID | 类型 | 位置 | 功能 |
|---------|------|------|------|
| `ivThumb` | `ImageView` | 占满整项 | 图片缩略图（Glide 加载，centerCrop） |
| `overlay` | `View` | 覆盖整项 | 选中半透明遮罩 (#407C8DFF) |
| `cbSelect` | `CheckBox` | 左上角 4dp | 选中勾选框（22×22dp） |
| `tvBadge` | `TextView` | 左下角 | 类型角标: "大"/"小"/"✓"（已下载） |
| `tvSize` | `TextView` | 右下角 | 尺寸信息: "400x300" |

### 2.4 切换中提示

| 元素 ID | 类型 | 位置 | 文字 |
|---------|------|------|------|
| `tvSwitching` | `TextView` | 屏幕中央悬浮 | "正在切换下一组，请稍等..." |

- **背景**: #80000000（半透明黑） | **圆角**: 通过背景 | **z轴**: 8dp

### 2.5 看图模式底栏

| 元素 ID | 类型 | 文字 | 位置（权重等分） | 功能 |
|---------|------|------|-----------------|------|
| `btnPrevGroup` | `Button` | "◀ 上一组" | 左端 | 上一组图片（禁用时 α=0.3） |
| `tvSelected` | `TextView` | "已选 N 张" | 中左 | 当前选择计数 |
| `btnDownload` | `Button` | "下载选中" | 中右 | 下载选中图片（下载中显示 "下载中 N/M"） |
| `btnNextGroup` | `Button` | "下一组 ▶" | 右端 | 下一组图片 |

**手势控制**: 向右滑动可退出看图模式（带半透明跟随效果）

---

## 3. 下载管理（DownloadActivity）

### 整体布局

```
┌──────────────────────────────────────────┐
│  顶栏 — 48dp                              │
│  [←]     下载管理      [清空]              │
├──────────────────────────────────────────┤
│                                          │
│   RecyclerView 下载列表示                   │
│   每项 72dp，包含：                        │
│   - 文件名（单行省略）                     │
│   - 进度条（下载中可见）                   │
│   - 状态文字                              │
│   - 操作按钮（▶/✕/↻）                    │
│                                          │
│   或空状态: "暂无下载记录"                 │
└──────────────────────────────────────────┘
```

### 3.1 顶栏

| 元素 ID | 类型 | 文字/图标 | 功能 |
|---------|------|-----------|------|
| `btnBack` | `Button` | "←" | 返回主界面 |
| 标题 | `TextView` | "下载管理" | 居中显示 |
| `btnClearAll` | `Button` | "清空"（红色 #FF6B6B） | 清空所有下载记录和文件 |

### 3.2 下载列表项（item_download.xml — 72dp）

| 元素 ID | 类型 | 功能 |
|---------|------|------|
| `tvFileName` | `TextView` | 文件名（单行，末尾省略） |
| `progressBar` | `ProgressBar` (horizontal) | 下载进度条（仅下载中可见） |
| `tvStatus` | `TextView` | 状态文字: "下载中 60% (12MB/20MB)" / "已完成" / "下载失败" |
| `btnAction` | `Button` | 操作按钮: ▶ 播放 / ✕ 取消 / ↻ 重试 |

**操作按钮在不同状态下的行为**:
- **下载中**: "✕" → 取消下载
- **已完成**: "▶" → 播放视频（`VideoPlayerActivity`）
- **下载失败**: "↻" → 重试下载
- **长按项目**: 弹出菜单「打开文件位置/删除文件」

---

## 4. 视频播放器（VideoPlayerActivity）

### 整体布局

```
┌──────────────────────────────────────────┐
│                                          │
│                                          │
│       Media3 ExoPlayer                   │
│       PlayerView（全屏）                  │
│                                          │
│                                          │
│  [←] 返回按钮（左上角）                   │
└──────────────────────────────────────────┘
```

| 元素 ID | 类型 | 位置 | 功能 |
|---------|------|------|------|
| `playerView` | `PlayerView` | 全屏 | 视频播放（ExoPlayer，支持 HLS/MP4） |
| `btnPlayerBack` | `Button` | 左上角 16dp | "←" 返回按钮 |

- **背景**: 纯黑 #FF000000
- **全屏沉浸模式**: 隐藏状态栏和导航栏

---

## 5. 弹窗/对话框 UI

### 5.1 设置菜单（btnBottomSettings 点击触发）

| 菜单项 | 功能 |
|--------|------|
| 「下载目录」 | 提示路径 "Download/K40Browser/"，打开系统下载管理器 |
| 「浏览历史」 | 显示最近历史列表，可清除（最多100条） |
| 「书签」 | 显示书签列表，支持管理和删除 |
| 「密码管理」 | 打开 `PasswordManageDialog` 管理保存的密码 |
| 「画廊设置」 | 复杂设置页（见下） |
| 「背景设置」 | 自定义背景图、透明度、阅读模式（见下） |
| 「下载管理」 | 打开 `DownloadActivity` |
| 「关于」 | 显示版本信息 |

### 5.2 画廊设置对话框（showGallerySettingsDialog）

| 设置项 | 控件类型 | 选项 |
|--------|---------|------|
| 显示模式 | `RadioGroup` | 分类浏览（全部/大图/小图）/ 只看大图 |
| 大图界限 | `RadioGroup` | 200pt / 400pt / 600pt / 800pt / 1000pt |
| 网格列数 | `RadioGroup` | 2列 / 3列 / 4列 |
| 每组数量 | `RadioGroup` | 6张 / 9张 / 12张 |
| 自动下载 | `SwitchCompat` | 打开画廊时自动下载当前组 |

### 5.3 背景设置对话框（showBgSettingsDialog）

| 设置项 | 控件类型 | 说明 |
|--------|---------|------|
| 预览图 | `ImageView` | 当前背景图片预览（180dp 高） |
| 「选择图片」 | `Button` | 打开系统图片选择器 |
| 透明度 | `SeekBar` | 0-100% 透明度滑块 |
| 阅读模式 | `SwitchCompat` | "网页白色变透明" 开关 |
| 「清除背景」 | `Button` | 重置为默认深色背景 |

### 5.4 标签页管理对话框（showTabDialog）

| 元素 | 说明 |
|------|------|
| 标题 | "标签页" |
| 内容 | `ScrollView` 内含 `GridLayout`，每行3列 |
| 每项 | 160×100dp WebView 缩略图 + 标题 + "×" 关闭按钮 |
| 当前标签 | 背景高亮 (#22FFFFFF) |
| 「关闭当前」 | 底部中性按钮 |
| 「关闭全部」 | 底部确认按钮（清空所有标签并重启） |

### 5.5 图片操作对话框（onImageLongPressed）

| 选项 | 功能 |
|------|------|
| 「保存图片」 | 直接下载当前图片到相册 |
| 「看图模式」 | 跳转到 ImageModeActivity |

### 5.6 图片下载中的 Toast 消息

| 消息 | 触发 |
|------|------|
| "该图片已下载过" | 重复下载同一图片 |
| "开始下载..." | 开始下载 |
| "已保存到相册" | 保存成功 |
| "跳过: ..." | 文件已存在被跳过 |
| "保存失败: ..." | 保存出错 |
| "下载完成" | 批量下载完成 |

---

## 6. 图标与颜色体系

### 6.1 矢量图标（`res/drawable/` — 全部为 XML Vector Drawable）

| 文件名 | 用途 | 使用位置 |
|--------|------|---------|
| `ic_home.xml` | 主页/房子图标 | 底栏第1项 |
| `ic_folder.xml` | 文件夹/下载图标 | 底栏第2项 |
| `ic_tab_grid.xml` | 网格/标签页图标 | 底栏第3项 |
| `ic_tab.xml` | 标签/画廊图标 | 底栏第4项 |
| `ic_back.xml` | 返回箭头 | 通用（drawable 中但未在布局中使用） |
| `ic_forward.xml` | 前进箭头 | 通用（drawable 中但未在布局中使用） |
| `ic_bookmark.xml` | 书签图标 | 通用（drawable 中但未在布局中使用）|
| `ic_search.xml` | 搜索图标 | 通用（drawable 中但未在布局中使用） |
| `ic_refresh.xml` | 刷新图标 | 通用（drawable 中但未在布局中使用） |
| `ic_settings.xml` | 设置齿轮 | 通用（drawable 中但未在布局中使用）|

> **注意**: 顶栏的 btnGo 和 btnRefresh 使用了 `@android:drawable/ic_menu_search` 和 `@android:drawable/ic_popup_sync`（系统内置图标），而非自定义 ic_search/ic_refresh。

### 6.2 形状背景（`res/drawable/`）

| 文件名 | 用途 |
|--------|------|
| `badge_bg.xml` | 标签页角标（小红点）背景 |
| `btn_accent.xml` | 强调色按钮背景（圆角蓝色） |
| `btn_primary.xml` | 主要按钮背景 |
| `btn_video_download.xml` | 视频下载按钮背景 |
| `fab_bg.xml` | 浮动按钮背景 |
| `top_bar_bg.xml` | 顶栏背景 |
| `url_input_bg.xml` | URL 输入框背景 |

### 6.3 颜色体系

| 颜色名 | 色值 | 用途 |
|--------|------|------|
| `primary` / `accent` | #7C8DFF | 主色调/强调色 — 图标、按钮、进度条、选中状态 |
| `primaryDark` | #6B7AEE | 深色主色调 |
| `accentGradientStart` | #7C8DFF | 渐变起点 |
| `accentGradientEnd` | #A78BFA | 渐变终点 |
| `background_dark` | #0F0F1A | 最底层背景 |
| `surface` | #1A1A2E | 顶栏/底栏/卡片表面 |
| `surfaceVariant` | #22223A | 次表面色 |
| `divider` | #2A2A3E | 分割线 |
| `text_light` | #E6E6E6 | 主文字色 |
| `text_sub` | #B0B0B0 | 次要文字色 |
| `text_disabled` | #666680 | 禁用文字色 |
| `card_bg` | #1E1E2E | 卡片/项目背景 |
| `btn_bg` | #2A2A3E | 按钮背景 |
| `overlay_blue` | #407C8DFF | 选择遮罩 |
| `badge_big` | #4CAF50 | 大图角标（绿色） |
| `badge_small` | #FF9800 | 小图角标（橙色） |

---

## 7. 交互行为汇总

### 7.1 主界面交互

| 操作 | 行为 |
|------|------|
| URL 输入 + 回车/Go | 自动补全 `https://`，域名搜索或百度搜索 |
| 点击刷新按钮 | 重新加载当前页面 |
| 返回键（无全屏/预览） | JS 画廊关闭 → WebView 后退 → 退出应用 |
| 返回键（全屏视频） | 退出全屏 |
| 返回键（图片查看器） | 退出查看模式 |

### 7.2 图片相关交互

| 操作 | 行为 |
|------|------|
| 浏览 .jpg/.png 等图片 URL | 自动显示浮动「下载图片」按钮 |
| 长按网页图片 | 弹出菜单「保存图片 / 看图模式」 |
| 点击网页图片 | JS 全屏预览（404×404 范围大图） |
| 看图模式向右滑动 | 退出看图模式 |

### 7.3 视频相关交互

| 操作 | 行为 |
|------|------|
| HTML5 视频全屏 | 捕获视频 URL，显示下载按钮 |
| 视频全屏时点击⬇ | 下载当前视频 |
| 非全屏时点击⬇ | 检测页面所有视频源，弹出选择列表 |

---

## 8. 优化建议概览（供 AI 参考）

| 类别 | 当前问题 | 建议方向 |
|------|---------|---------|
| **一致性** | 顶栏使用系统图标（`@android:drawable`），底栏使用自定义 `ic_` 图标 | 统一为自定义图标风格 |
| **图标风格** | 书签和设置使用 Unicode 字符（☆⚙）而非矢量图标 | 替换为 SVG/Vector Drawable |
| **间距** | 顶栏内边距 6dp，底栏 4dp，不均匀 | 统一为对称内边距 |
| **反馈** | 操作反馈仅用 Toast，无动画反馈 | 添加按钮点击涟漪反馈 |
| **无障碍** | 部分元素缺少 `contentDescription` | 补全无障碍标签 |
| **层次感** | 顶栏/底栏 elevation=4dp，但 WebView 内容无分割 | 增强阴影或添加分割线 |
| **颜色** | 图标全部使用纯色 #7C8DFF，无状态区分 | 添加选中/非选状态色 |
