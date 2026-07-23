// ==UserScript==
// @name         VIA图片画廊下载器 v3 (WebView移植版)
// @version      3.0
// ==/UserScript==

(function() {
    'use strict';

    /* ========== 配置 ========== */
    const CFG = {
        bigThreshold: 400,
        gridColumns: 3,
        groupSize: 9,
        scanInterval: 3000,         // 定时扫描间隔(ms)，应对动态加载
        mutationDebounce: 500,      // DOM变化后延迟扫描(ms)
        minDimension: 24,           // 图片最小尺寸(px)，低于此值的元素视为图标/装饰图
        autoDownload: false,
    };

    /* ========== 状态 ========== */
    let allImages = [];
    let selectedIds = new Set();
    let currentFilter = 'all';
    let panelOpen = false;
    let downloading = false;
    let scanTimer = null;
    let mutationTimer = null;
    let observer = null;
    let currentGroup = 0;       // 3×3 当前第几组
    let downloadedIds = new Set(); // 已下载的图片ID
    let currentSort = 'default'; // 排序：default | size-asc | size-desc | url-asc | url-desc
    let searchQuery = '';       // 搜索关键词
    var GROUP_SIZE = 9;       // 每组数量（可在 openPanel 中由配置覆盖）
    let pageUrl = location.href;



    /* ========== DOM 工具 ========== */
    const $ = (s, c) => (c || document).querySelector(s);
    const $$ = (s, c) => Array.from((c || document).querySelectorAll(s));

    /* ========== Toast ========== */
    function toast(msg, dur) {
        dur = dur || 1500;
        const old = document.querySelector('.via-toast');
        if (old) old.remove();
        const el = document.createElement('div');
        el.className = 'via-toast';
        el.textContent = msg;
        el.style.animation = 'viaToastShow ' + dur + 'ms ease forwards';
        el.style.cssText = 'position:fixed;top:50%;left:50%;transform:translate(-50%,-50%);' +
            'background:rgba(0,0,0,0.82);color:#fff;padding:14px 28px;border-radius:12px;' +
            'font-size:15px;z-index:9999999;max-width:80%;text-align:center;pointer-events:none;';
        document.body.appendChild(el);
        var removeFn = function() { if (el.parentNode) el.remove(); };
        el.addEventListener('animationend', removeFn);
        return el;
    }
    function hideToast() {
        var t = document.querySelector('.via-toast');
        if (t) { t.remove(); }
    }

    /* ========== 图片扫描 ========== */
    function scanImages() {
        const seen = new Set(allImages.map(i => i.src));
        const newImgs = [];
        let found = false;

        // 方式1: 扫描 <img> 标签
        $$('img').forEach(img => {
            const src = resolveSrc(img);
            if (!src || seen.has(src)) return;
            seen.add(src);
            found = true;
            const nw = img.naturalWidth || img.width || 0;
            const nh = img.naturalHeight || img.height || 0;
            newImgs.push(makeImage(src, nw, nh, img.alt || ''));
        });

        // 方式2: 扫描 background-image
        $$('[style*="background-image"], [style*="background"], [style*="url("]').forEach(el => {
            try {
                const bg = window.getComputedStyle(el).backgroundImage;
                if (!bg || bg === 'none') return;
                const urls = [...bg.matchAll(/url\(["']?([^"')]+)["']?\)/g)];
                urls.forEach(m => {
                    let url = m[1];
                    if (!url || url.startsWith('data:') || url.startsWith('blob:')) return;
                    if (!url.startsWith('http')) {
                        try { url = new URL(url, location.href).href; } catch(e) { return; }
                    }
                    if (seen.has(url)) return;
                    seen.add(url);
                    found = true;
                    newImgs.push(makeImage(url, 0, 0, 'background'));
                });
            } catch(e) {}
        });

        // 方式3: 扫描 vue 模板中的图片链接 (v-html渲染后的 #content)
        const contentEl = document.getElementById('content');
        if (contentEl) {
            $$('img', contentEl).forEach(img => {
                const src = resolveSrc(img);
                if (!src || seen.has(src)) return;
                seen.add(src);
                found = true;
                const nw = img.naturalWidth || img.width || 0;
                const nh = img.naturalHeight || img.height || 0;
                newImgs.push(makeImage(src, nw, nh, img.alt || ''));
            });
        }

        // 方式4: 扫描 <video poster> 视频缩略图
        $$('video').forEach(function(video) {
            var poster = video.poster;
            if (!poster || seen.has(poster) || poster.indexOf('data:') === 0) return;
            if (!poster.startsWith('http')) {
                try { poster = new URL(poster, location.href).href; } catch(e) { return; }
            }
            seen.add(poster);
            found = true;
            newImgs.push(makeImage(poster, video.videoWidth || 0, video.videoHeight || 0, '视频'));
        });
        // 方式5: 扫描 <a href="*.mp4"> 等视频链接
        $$('a').forEach(function(a) {
            var href = a.href || (a.dataset && (a.dataset.href || a.dataset.url)) || '';
            if (!href || !href.startsWith('http')) return;
            var clean = href.split('?')[0].split('#')[0].toLowerCase();
            var isVideo = clean.indexOf('.mp4') > 0 || clean.indexOf('.webm') > 0 ||
                clean.indexOf('.m3u8') > 0 || clean.indexOf('.flv') > 0 ||
                clean.indexOf('.avi') > 0 || clean.indexOf('.mov') > 0;
            if (!isVideo) return;
            var thumb = a.querySelector('img');
            var thumbSrc = thumb ? (thumb.src || thumb.dataset.src || '') : '';
            if (thumbSrc && !seen.has(thumbSrc) && thumbSrc.startsWith('http')) {
                seen.add(thumbSrc);
                found = true;
                newImgs.push(makeImage(thumbSrc, 0, 0, '视频'));
            } else if (!seen.has(href)) {
                seen.add(href);
                found = true;
                newImgs.push(makeImage(href, 0, 0, '视频'));
            }
        });

        if (found && newImgs.length > 0) {
            allImages.push(...newImgs);
            if (allImages.length > 300) allImages = allImages.slice(-300);
            newImgs.forEach(i => selectedIds.add(i.id));
            if (panelOpen) {
                renderGrid();
                updateStats();
            }
            return true;
        }
        return false;
    }

    function resolveSrc(img) {
        let src = img.src || img.dataset.src || img.dataset.original || img.dataset.url || '';
        if (!src || src.startsWith('data:') || src.startsWith('blob:')) {
            // 检查 srcset
            if (img.srcset) {
                const candidates = img.srcset.split(',')
                    .map(s => s.trim().split(/\s+/)[0])
                    .filter(Boolean);
                if (candidates.length) src = candidates[candidates.length - 1];
            }
            // 再从 currentSrc 获取
            if ((!src || src.startsWith('data:')) && img.currentSrc && !img.currentSrc.startsWith('data:')) {
                src = img.currentSrc;
            }
        }
        if (!src) return '';
        // 处理 protocol-relative URLs (//example.com/img.jpg)
        if (src.startsWith('//')) src = location.protocol + src;
        if (!src.startsWith('http')) {
            try { src = new URL(src, location.href).href; } catch(e) { return ''; }
        }
        // 通用尺寸过滤：剔除过小的图标/装饰图（不依赖 URL 关键词）
        const w = img.naturalWidth || img.width || (img.getBoundingClientRect ? Math.round(img.getBoundingClientRect().width) : 0);
        const h = img.naturalHeight || img.height || (img.getBoundingClientRect ? Math.round(img.getBoundingClientRect().height) : 0);
        if ((w > 0 || h > 0) && w < CFG.minDimension && h < CFG.minDimension) return '';
        return src;
    }

    function makeImage(src, w, h, alt) {
        const id = 'img_' + (allImages.length + Math.random().toString(36).slice(2, 8));
        return {
            id, src, width: w, height: h,
            isBig: (w > 0 && h > 0 && w > CFG.bigThreshold && h > CFG.bigThreshold),
            alt: alt || '',
            ext: getExt(src),
        };
    }

    function getExt(url) {
        try {
            const clean = url.split('?')[0].split('#')[0];
            const ext = clean.split('.').pop().toLowerCase();
            if (['jpg','jpeg','png','gif','webp','bmp','svg','ico','avif'].includes(ext)) return ext;
        } catch(e) {}
        return 'jpg';
    }

    /* ========== XHR / Fetch 拦截 ========== */
    function setupInterceptors() {
        // 每个页面只安装一次拦截器，防止多层嵌套
        if (window.__viaInterceptorsSet) return;
        window.__viaInterceptorsSet = true;
        // 拦截 XMLHttpRequest
        const origOpen = XMLHttpRequest.prototype.open;
        XMLHttpRequest.prototype.open = function(method, url) {
            this._viaUrl = url;
            this._viaMethod = method;
            const origOnLoad = this.onload;
            const self = this;
            this.addEventListener('load', function() {
                try {
                    if (self.status === 200) {
                        const respText = self.responseText || '';
                        if (respText.length > 50 && respText.length < 5000000) {
                            processResponse(respText, self._viaUrl);
                        }
                    }
                } catch(e) {}
                if (typeof origOnLoad === 'function') origOnLoad.call(self, arguments);
            });
            return origOpen.apply(this, arguments);
        };

        // 拦截 fetch
        const origFetch = window.fetch || window.fetch;
        if (typeof origFetch === 'function') {
            window.fetch = function(input, init) {
                const url = typeof input === 'string' ? input : (input instanceof Request ? input.url : '');
                return origFetch.apply(this, arguments).then(function(response) {
                    if (response.ok && response.status === 200) {
                        const clone = response.clone();
                        clone.text().then(function(text) {
                            if (text && text.length > 50 && text.length < 5000000) {
                                processResponse(text, url);
                            }
                        }).catch(function() {});
                    }
                    return response;
                }).catch(function(err) {
                    throw err;
                });
            };
        }
    }

    function processResponse(text, url) {
        // 只处理包含图片信息的JSON响应
        if (!text.includes('http')) return;
        let data;
        try { data = JSON.parse(text); } catch(e) { return; }

        // 尝试从各种可能的格式中提取图片URL
        const urls = new Set();
        extractUrls(data, urls, 3);

        if (urls.size === 0) return;

        const seen = new Set(allImages.map(i => i.src));
        const newImgs = [];
        urls.forEach(src => {
            if (seen.has(src)) return;
            seen.add(src);
            newImgs.push(makeImage(src, 0, 0, ''));
        });

        if (newImgs.length > 0) {
            allImages.push(...newImgs);
            if (allImages.length > 300) allImages = allImages.slice(-300);
            newImgs.forEach(i => selectedIds.add(i.id));
            if (panelOpen) {
                renderGrid();
                updateStats();
            }
        }
    }

    function extractUrls(obj, set, depth) {
        if (depth <= 0 || typeof obj !== 'object' || obj === null) return;
        if (Array.isArray(obj)) {
            obj.forEach(item => extractUrls(item, set, depth - 1));
            return;
        }
        for (const key of Object.keys(obj)) {
            const val = obj[key];
            if (typeof val === 'string') {
                if (/^https?:\/\/.+\.(jpg|jpeg|png|gif|webp|bmp|avif)(\?|#|$)/i.test(val)) {
                    set.add(val);
                } else if (typeof val === 'string' && val.startsWith('http') && key.toLowerCase().includes('image')) {
                    // "image": "http://..." 这种格式
                    if (/^https?:\/\//.test(val)) set.add(val);
                }
            } else if (typeof val === 'object' && val !== null) {
                extractUrls(val, set, depth - 1);
            }
        }
    }

    /* ========== MutationObserver ========== */
    function setupMutationObserver() {
        if (observer) observer.disconnect();
        observer = new MutationObserver(function(mutations) {
            // 面板关闭时不处理 DOM 变化
            if (!panelOpen) return;
            let hasImageChanges = false;
            for (const m of mutations) {
                if (m.type === 'childList' && m.addedNodes.length > 0) {
                    for (const node of m.addedNodes) {
                        if (node.nodeType === 1) {
                            if (node.tagName === 'IMG' || node.querySelector('img')) {
                                hasImageChanges = true;
                                break;
                            }
                            // 检查 style 中是否有 background-image
                            if (node.style && node.style.backgroundImage && node.style.backgroundImage !== 'none') {
                                hasImageChanges = true;
                                break;
                            }
                        }
                    }
                }
                if (m.type === 'attributes' &&
                    (m.attributeName === 'src' || m.attributeName === 'style' ||
                     m.attributeName === 'data-src' || m.attributeName === 'class')) {
                    hasImageChanges = true;
                }
            }
            if (hasImageChanges) {
                clearTimeout(mutationTimer);
                mutationTimer = setTimeout(() => {
                    if (scanImages()) {
                        if (panelOpen) {
                            renderGrid();
                            updateStats();
                        }
                    }
                }, CFG.mutationDebounce);
            }
        });

        observer.observe(document.body, {
            childList: true,
            subtree: true,
            attributes: true,
            attributeFilter: ['src', 'style', 'data-src', 'data-original', 'class'],
        });
    }

    /* ========== 定时扫描 ========== */
    function startPeriodicScan() {
        if (scanTimer) clearInterval(scanTimer);
        scanTimer = setInterval(() => {
            // 面板关闭时不扫描，避免无用 DOM 遍历
            if (!panelOpen) return;
            // 如果页面 URL 变了，重新初始化
            if (location.href !== pageUrl) {
                pageUrl = location.href;
                allImages = [];
                selectedIds.clear();
            }
            if (scanImages() && panelOpen) {
                renderGrid();
                updateStats();
            }
        }, CFG.scanInterval);
    }

    /* ========== 侧滑手势 ========== */
    // 侧滑由 Android 系统返回手势处理（onBackPressed → 关闭画廊）

    /* ========== 主面板 ========== */
    let panel = null;
    let grid = null;

    function openPanel() {
        if (panel) { panel.remove(); panel = null; }
        toast('正在加载画廊，请稍等', 5000);
        // 每次打开画廊重新读取配置，确保用户设置立即生效
        if (window.__viaConfig) {
            if (window.__viaConfig.bigThreshold) CFG.bigThreshold = window.__viaConfig.bigThreshold;
            if (window.__viaConfig.gridColumns) CFG.gridColumns = window.__viaConfig.gridColumns;
            if (window.__viaConfig.groupSize) { CFG.groupSize = window.__viaConfig.groupSize; GROUP_SIZE = CFG.groupSize; }
            if (window.__viaConfig.autoDownload) CFG.autoDownload = window.__viaConfig.autoDownload;
            currentFilter = window.__viaConfig.bigOnly ? 'big' : 'all';
        } else {
            currentFilter = 'all';
        }
        // 用新阈值重算所有图片的 isBig，解决扫描时和打开面板时阈值不一致的问题
        var newThreshold = CFG.bigThreshold;
        for (var i = 0; i < allImages.length; i++) {
            var img = allImages[i];
            img.isBig = (img.width > 0 && img.height > 0 && img.width > newThreshold && img.height > newThreshold);
        }
        panelOpen = true;
        window.__viaGalleryOpen = true;
        currentGroup = 0;

        panel = document.createElement('div');
        panel.className = 'via-gallery-panel';
        panel.innerHTML = `
            <div class="via-header">
                <div class="via-header-title"><span class="via-icon">🖼️</span><span id="via-group-info">第 1/1 组</span></div>
                <div class="via-header-actions">
                    <button class="via-btn via-btn-sm via-btn-close" data-action="close">✕</button>
                </div>
            </div>
            <div class="via-toolbar" id="via-toolbar">
                <div class="via-filter-group">
                    <button class="via-filter-btn active" data-filter="all">全部 <span class="via-badge" id="badge-all">0</span></button>
                    <button class="via-filter-btn" data-filter="big">大图 <span class="via-badge" id="badge-big">0</span></button>
                    <button class="via-filter-btn" data-filter="small">小图 <span class="via-badge" id="badge-small">0</span></button>
                </div>
                <div class="via-toolbar-row">
                    <input type="text" class="via-search-input" id="via-search" placeholder="搜索URL/文件名...">
                    <select class="via-sort-select" id="via-sort">
                        <option value="default">默认</option>
                        <option value="size-desc">尺寸 ↓</option>
                        <option value="size-asc">尺寸 ↑</option>
                        <option value="url-asc">URL A-Z</option>
                        <option value="url-desc">URL Z-A</option>
                    </select>
                </div>
            </div>
            <div class="via-grid-wrapper">
                <div class="via-grid" id="via-grid"></div>
                <div class="via-empty" id="via-empty" style="display:none;">
                    <div class="via-empty-icon">📭</div>
                    <div style="margin:8px 0;">没有找到图片</div>
                    <button class="via-btn via-btn-primary via-btn-sm" data-action="rescan">重新扫描</button>
                </div>
            </div>
            <div class="via-progress" id="via-progress" style="display:none;">
                <div class="via-progress-bar"><div class="via-progress-fill" id="via-progress-fill"></div></div>
                <span class="via-progress-text" id="via-progress-text">0/0</span>
            </div>
            <div class="via-footer">
                <button class="via-btn via-btn-nav" id="via-btn-prev" data-action="prev-group">◀ 上一组</button>
                <button class="via-btn via-download-btn" data-action="download">✅ 下载</button>
                <button class="via-btn via-btn-nav" id="via-btn-next" data-action="next-group">下一组 ▶</button>
                <button class="via-btn via-btn-sm via-btn-secondary" data-action="rescan">🔄</button>
            </div>
        `;
        Object.assign(panel.style, {
            position: 'fixed', top: '0', left: '0', right: '0', bottom: '0',
            zIndex: '999990', display: 'flex', flexDirection: 'column',
            background: '#1a1a2e', color: '#eee',
            fontFamily: '-apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Noto Sans SC", sans-serif',
            fontSize: '14px',
            animation: 'viaSlideUp 0.25s ease',
        });
        document.body.appendChild(panel);
        injectStyles();
        // 根据配置显示/隐藏过滤标签
        var tb = $('#via-toolbar');
        if (tb) tb.style.display = (window.__viaConfig && window.__viaConfig.bigOnly) ? 'none' : '';
        bindEvents();
        renderGrid();
        updateStats();

        // 打开面板时恢复 MutationObserver
        setupMutationObserver();

        // 空状态提示：由 MutationObserver + 定时轮询自动处理，无需硬延时扫描
        if (allImages.length > 0) {
            waitForImagesLoaded(function() {
                hideToast();
                // 自动下载（如果设置开启）
                if (CFG.autoDownload) {
                    downloadGroup();
                }
            });
        } else {
            hideToast();
        }
    }

    function closePanel() {
        toast('正在关闭画廊，请稍等', 5000);
        window.__viaTransitioning = true;
        if (panel) { panel.remove(); panel = null; }
        panelOpen = false;
        // 面板关闭时断开 MutationObserver，减少无用 DOM 回调
        if (observer) { observer.disconnect(); observer = null; }
        // 关闭全屏（如果打开）
        if (fsViewer) { fsViewer.remove(); fsViewer = null; fsImages = []; }
        setTimeout(function() { hideToast(); window.__viaTransitioning = false; }, 200);
    }

    /* ========== 渲染网格 ========== */
    function getFiltered() {
        var list = allImages;
        if (currentFilter === 'big') list = list.filter(i => i.isBig);
        if (currentFilter === 'small') list = list.filter(i => !i.isBig);
        // 搜索过滤
        if (searchQuery) {
            var q = searchQuery.toLowerCase();
            list = list.filter(i => i.src.toLowerCase().indexOf(q) >= 0 || i.alt.toLowerCase().indexOf(q) >= 0);
        }
        // 排序
        if (currentSort === 'size-asc') list = list.slice().sort(function(a,b) { return (a.width*a.height) - (b.width*b.height); });
        else if (currentSort === 'size-desc') list = list.slice().sort(function(a,b) { return (b.width*b.height) - (a.width*a.height); });
        else if (currentSort === 'url-asc') list = list.slice().sort(function(a,b) { return a.src < b.src ? -1 : a.src > b.src ? 1 : 0; });
        else if (currentSort === 'url-desc') list = list.slice().sort(function(a,b) { return b.src < a.src ? -1 : b.src > a.src ? 1 : 0; });
        return list;
    }

    function renderGrid() {
        if (!panel) return;
        grid = $('#via-grid');
        const empty = $('#via-empty');
        const list = getFiltered();
        if (list.length === 0) {
            grid.innerHTML = '';
            empty.style.display = 'flex';
            return;
        }
        empty.style.display = 'none';

        // 3×3 分组：按当前组取9张
        var totalCount = list.length;
        var totalGroups = Math.ceil(totalCount / GROUP_SIZE);
        if (currentGroup >= totalGroups) currentGroup = totalGroups - 1;
        if (currentGroup < 0) currentGroup = 0;

        var start = currentGroup * GROUP_SIZE;
        var groupList = list.slice(start, start + GROUP_SIZE);

        // 更新组信息
        var info = $('#via-group-info');
        if (info) info.textContent = '第 ' + (currentGroup + 1) + '/' + (totalGroups || 1) + ' 组（共' + totalCount + '张）';

        // 首次进入当前组时全选，之后保留用户手动取消的选择
        if (window.__viaAutoGroup !== currentGroup) {
            groupList.forEach(function(img) { selectedIds.add(img.id); });
            window.__viaAutoGroup = currentGroup;
        }

        let html = '';
        groupList.forEach(img => {
            var downloaded = downloadedIds.has(img.id);
            var checked = downloaded ? 'checked disabled' : 'checked';
            var dim = (img.width && img.height) ? img.width + '×' + img.height : '?×?';
            var badgeCls = img.isBig ? 'big' : 'small';
            html += '<div class="via-grid-item" data-id="' + img.id + '">';
            html += '  <label class="via-cb-wrap">';
            html += '    <input type="checkbox" class="via-cb" data-id="' + img.id + '" ' + checked + '>';
            html += '    <span class="via-cb-mark"></span>';
            html += '  </label>';
            html += '  <div class="via-thumb">';
            html += '    <img data-src="' + escHtml(img.src) + '" src="data:image/svg+xml,%3Csvg xmlns=\'http://www.w3.org/2000/svg\' width=\'24\' height=\'24\'%3E%3Crect fill=\'%23222\' width=\'24\' height=\'24\'/%3E%3C/svg%3E" class="via-thumb-img via-lazy" onerror="this.onerror=null;this.parentElement.classList.add(\'via-thumb-err\');this.style.display=\'none\'">';
            html += '    <div class="via-thumb-ov">';
            if (downloaded) {
                html += '      <span class="via-dl-badge">✅</span>';
            }
            html += '      <span class="via-thumb-badge ' + badgeCls + '">' + (badgeCls === 'big' ? '大' : '小') + '</span>';
            html += '      <span class="via-thumb-dim">' + dim + '</span>';
            html += '    </div>';
            html += '  </div>';
            html += '</div>';
        });
        grid.innerHTML = html;

        // 事件委托：整个网格一个监听器
        if (!grid._viaEventsSet) {
            // 点击网格项 = 切换选中/取消选中（复选框由 change 事件处理）
            grid.addEventListener('click', function(e) {
                var item = e.target.closest('.via-grid-item');
                if (!item) return;
                // 点复选框本身由 change 事件处理，点击覆盖层不处理
                if (e.target.closest('.via-cb-wrap') || e.target.closest('.via-thumb-ov')) return;
                var id = item.dataset.id;
                if (downloadedIds.has(id)) return;
                var cb = item.querySelector('.via-cb');
                if (!cb || cb.disabled) return;
                cb.checked = !cb.checked;
                if (cb.checked) selectedIds.add(id);
                else selectedIds.delete(id);
            });
            // 点击复选框直接更新 selectedIds
            grid.addEventListener('change', function(e) {
                var cb = e.target.closest('.via-cb');
                if (!cb || cb.disabled) return;
                var id = cb.dataset.id;
                if (cb.checked) selectedIds.add(id);
                else selectedIds.delete(id);
            });
            grid._viaEventsSet = true;
        }
        updateSelectionUI();
        updateNavButtons(totalGroups);
        // 触发懒加载（IntersectionObserver）
        initLazyThumbs();
        // 计算九宫格高度，让 3×3 填满屏幕无需滚动
        resizeGridToFit();
    }

    /* ========== 懒加载 ========== */
    var lazyObserver = null;
    function initLazyThumbs() {
        // 清理旧 observer
        if (lazyObserver) { lazyObserver.disconnect(); lazyObserver = null; }
        if (typeof IntersectionObserver === 'undefined') {
            // 不支持 IntersectionObserver 的浏览器：立即全部加载
            $$('.via-lazy', grid).forEach(function(img) {
                if (img.dataset.src) { img.src = img.dataset.src; img.classList.remove('via-lazy'); }
            });
            return;
        }
        lazyObserver = new IntersectionObserver(function(entries) {
            entries.forEach(function(entry) {
                if (entry.isIntersecting) {
                    var img = entry.target;
                    if (img.dataset.src) {
                        img.src = img.dataset.src;
                        img.classList.remove('via-lazy');
                    }
                    lazyObserver.unobserve(img);
                }
            });
        }, { rootMargin: '200px' });
        $$('.via-lazy', grid).forEach(function(img) { lazyObserver.observe(img); });
    }

    /** 等待当前网格中所有图片加载完成 */
    function waitForImagesLoaded(cb) {
        var imgs = $$('.via-thumb-img', grid);
        if (imgs.length === 0) { cb(); return; }
        var pending = imgs.length;
        var check = function() { if (--pending <= 0) cb(); };
        imgs.forEach(function(img) {
            if (img.complete && img.naturalWidth > 0) { check(); return; }
            img.addEventListener('load', check);
            img.addEventListener('error', check);
        });
    }

    function updateNavButtons(totalGroups) {
        var prevBtn = $('#via-btn-prev');
        var nextBtn = $('#via-btn-next');
        if (prevBtn) prevBtn.style.opacity = currentGroup <= 0 ? '0.3' : '1';
        if (nextBtn) nextBtn.style.opacity = currentGroup >= totalGroups - 1 ? '0.3' : '1';
    }

    function updateThumbDim(thumbImg) {
        var nw = thumbImg.naturalWidth, nh = thumbImg.naturalHeight;
        if (!nw || !nh) return;
        var item = thumbImg.closest('.via-grid-item');
        if (!item) return;
        var id = item.dataset.id;
        var img = allImages.find(function(i) { return i.id === id; });
        if (!img) return;
        if (img.width >= nw && img.height >= nh) return;
        var wasBig = img.isBig;
        img.width = nw;
        img.height = nh;
        img.isBig = (nw > CFG.bigThreshold && nh > CFG.bigThreshold);
        if (wasBig !== img.isBig && panelOpen) {
            renderGrid();
            return;
        }
        var dim = item.querySelector('.via-thumb-dim');
        if (dim) dim.textContent = nw + '×' + nh;
        updateStats();
    }

    /* 让 3×3 九宫格填满屏幕高度，无需滚动 */
    function resizeGridToFit() {
        var wrapper = document.querySelector('.via-grid-wrapper');
        var gridEl = document.getElementById('via-grid');
        if (!wrapper || !gridEl || !panel) return;
        // 计算可用高度 = 面板高度 - header - toolbar - footer - progress - padding
        var header = panel.querySelector('.via-header');
        var toolbar = document.getElementById('via-toolbar');
        var footer = panel.querySelector('.via-footer');
        var progress = document.getElementById('via-progress');
        var used = 0;
        if (header) used += header.offsetHeight;
        if (toolbar && toolbar.style.display !== 'none') used += toolbar.offsetHeight;
        if (footer) used += footer.offsetHeight;
        if (progress && progress.style.display !== 'none') used += progress.offsetHeight;
        used += 8; // padding
        var availH = panel.offsetHeight - used;
        if (availH > 0) {
            var rows = Math.ceil(CFG.gridColumns > 0 ? 9 / CFG.gridColumns : 3);
            var rowH = Math.floor((availH - (rows - 1) * 6) / rows); // gap=6px
            gridEl.style.gridTemplateRows = 'repeat(' + rows + ', ' + rowH + 'px)';
        }
        // 移除滚动条
        wrapper.style.overflow = 'hidden';
    }

    function updateStats() {
        var big = 0, small = 0;
        for (var i = 0; i < allImages.length; i++) {
            if (allImages[i].isBig) big++; else small++;
        }
        var allEl = $('#badge-all'); if (allEl) allEl.textContent = allImages.length;
        var bigEl = $('#badge-big'); if (bigEl) bigEl.textContent = big;
        var smEl = $('#badge-small'); if (smEl) smEl.textContent = small;
    }

    function updateSelectionUI() {
        var list = getFiltered();
        var start = currentGroup * GROUP_SIZE;
        var groupList = list.slice(start, start + GROUP_SIZE);
        // 同步复选框状态
        $$('.via-cb', grid).forEach(function(cb) {
            if (!cb.disabled) cb.checked = selectedIds.has(cb.dataset.id);
        });
    }

    /* ========== 过滤 ========== */
    function setFilter(f) {
        currentFilter = f;
        $$('.via-filter-btn').forEach(b => b.classList.toggle('active', b.dataset.filter === f));
        renderGrid();
    }

    /* ========== 3×3 组操作 ========== */
    function prevGroup() {
        if (currentGroup <= 0) return;
        currentGroup--;
        renderGrid();
    }

    function nextGroup() {
        var list = getFiltered();
        var totalGroups = Math.ceil(list.length / GROUP_SIZE);
        if (currentGroup >= totalGroups - 1) return;
        currentGroup++;
        renderGrid();
    }

    function downloadGroup() {
        if (downloading) return;
        var list = getFiltered();
        var start = currentGroup * GROUP_SIZE;
        var groupList = list.slice(start, start + GROUP_SIZE);
        var toDownload = groupList.filter(function(img) { return selectedIds.has(img.id) && !downloadedIds.has(img.id); });
        if (toDownload.length === 0) { toast('没有可下载的图片'); return; }

        downloading = true;
        try {
            var items = [];
            toDownload.forEach(function(img, i) {
                var imgUrl = img.src || img.url || '';
                if (!imgUrl) return;
                if (imgUrl.indexOf('//') === 0) imgUrl = location.protocol + imgUrl;
                else if (imgUrl.indexOf('/') === 0) imgUrl = location.origin + imgUrl;
                else if (imgUrl.indexOf('http') !== 0 && imgUrl.indexOf('//') !== 0) {
                    try { imgUrl = new URL(imgUrl, location.href).href; } catch(e) { return; }
                }
                var ts = new Date();
                var mm = ('0' + (ts.getMonth()+1)).slice(-2);
                var dd = ('0' + ts.getDate()).slice(-2);
                var hh = ('0' + ts.getHours()).slice(-2);
                var mi = ('0' + ts.getMinutes()).slice(-2);
                var ss = ('0' + ts.getSeconds()).slice(-2);
                var name = (img.isBig ? '大图' : '小图') + '_' + mm + dd + '_' + hh + mi + ss + '_' + (i+1) + '.' + (img.ext || 'png');
                items.push({ url: imgUrl, name: name });
                // 标记已下载
                downloadedIds.add(img.id);
                selectedIds.delete(img.id);
            });

            if (items.length === 0) { toast('没有可下载的图片'); downloading = false; return; }
            Android.startBatchDownload(JSON.stringify(items));
        } catch(e) {
            toast('下载失败: ' + e.message);
        }

        downloading = false;
        // 更新UI显示已下载标记
        renderGrid();
        // 自动跳到下一组（由 waitForImagesLoaded 真实回调驱动，无硬延时）
        var list2 = getFiltered();
        if (currentGroup < Math.ceil(list2.length / GROUP_SIZE) - 1) {
            window.__viaTransitioning = true;
            nextGroup();
            waitForImagesLoaded(function() {
                window.__viaTransitioning = false;
            });
        }
    }

    /* ========== 下载进度 ========== */
    function updateProgress(current, total) {
        var bar = document.getElementById('via-progress');
        var fill = document.getElementById('via-progress-fill');
        var text = document.getElementById('via-progress-text');
        if (!bar || !fill || !text) return;
        if (total <= 0) { bar.style.display = 'none'; return; }
        bar.style.display = 'flex';
        var pct = Math.min(100, Math.round((current / total) * 100));
        fill.style.width = pct + '%';
        text.textContent = current + '/' + total;
        if (current >= total) {
            setTimeout(function() { bar.style.display = 'none'; }, 2000);
        }
    }

    /* ========== 全屏预览 ========== */
    var fsViewer = null;
    var fsImages = [];
    var fsIndex = 0;
    var fsZoomLevel = 1;

    function openFullscreen(imgId) {
        var list = getFiltered();
        var idx = -1;
        for (var i = 0; i < list.length; i++) { if (list[i].id === imgId) { idx = i; break; } }
        if (idx < 0) return;
        fsImages = list;
        fsIndex = idx;
        fsZoomLevel = 1;

        if (fsViewer) { fsViewer.remove(); fsViewer = null; }
        fsViewer = document.createElement('div');
        fsViewer.className = 'via-fs-viewer';
        fsViewer.innerHTML =
            '<div class="via-fs-bg" id="via-fs-bg"></div>' +
            '<img class="via-fs-img" id="via-fs-img" src="' + escHtml(list[idx].src) + '" alt="">' +
            '<div class="via-fs-counter" id="via-fs-counter">' + (idx + 1) + ' / ' + list.length + '</div>' +
            '<div class="via-fs-toolbar">' +
            '<button class="via-fs-btn" data-action="fs-save">💾 保存</button>' +
            '<button class="via-fs-btn" data-action="fs-share">📤 分享</button>' +
            '<button class="via-fs-btn via-fs-btn-close" data-action="fs-close">✕</button></div>';
        document.body.appendChild(fsViewer);
        preloadAdjacent();

        document.getElementById('via-fs-bg').addEventListener('click', closeFullscreen);
        fsViewer.addEventListener('click', function(e) {
            var btn = e.target.closest('[data-action]');
            if (!btn) return;
            switch (btn.dataset.action) {
                case 'fs-close': closeFullscreen(); break;
                case 'fs-save': saveCurrentFsImage(); break;
                case 'fs-share': shareCurrentFsImage(); break;
            }
        });

        // 触摸滑动
        var fsTouchStartX = 0, fsTouchStartY = 0, fsTouchTime = 0;
        var fsImg = document.getElementById('via-fs-img');
        fsImg.addEventListener('touchstart', function(e) {
            fsTouchStartX = e.touches[0].clientX;
            fsTouchStartY = e.touches[0].clientY;
            fsTouchTime = Date.now();
            fsZoomLevel = 1;
            fsImg.style.transform = '';
        }, {passive: true});
        fsImg.addEventListener('touchend', function(e) {
            var dx = e.changedTouches[0].clientX - fsTouchStartX;
            var dy = e.changedTouches[0].clientY - fsTouchStartY;
            var dt = Date.now() - fsTouchTime;
            if (Math.abs(dx) > 80 && Math.abs(dx) > Math.abs(dy) * 1.5) {
                if (dx < 0 && fsIndex < fsImages.length - 1) navigateFS(1);
                else if (dx > 0 && fsIndex > 0) navigateFS(-1);
            }
        }, {passive: true});

        // 双指缩放
        var fsLastDist = 0;
        fsImg.addEventListener('touchstart', function(e) {
            if (e.touches.length === 2) {
                fsLastDist = Math.hypot(e.touches[0].clientX - e.touches[1].clientX, e.touches[0].clientY - e.touches[1].clientY);
            }
        }, {passive: true});
        fsImg.addEventListener('touchmove', function(e) {
            if (e.touches.length === 2) {
                e.preventDefault();
                var dist = Math.hypot(e.touches[0].clientX - e.touches[1].clientX, e.touches[0].clientY - e.touches[1].clientY);
                var scale = dist / fsLastDist;
                fsZoomLevel = Math.max(1, Math.min(5, fsZoomLevel * scale));
                fsImg.style.transform = 'scale(' + fsZoomLevel + ')';
                fsLastDist = dist;
            }
        }, {passive: false});
    }

    function closeFullscreen() {
        if (fsViewer) { fsViewer.remove(); fsViewer = null; }
        fsImages = [];
    }

    function navigateFS(dir) {
        fsIndex += dir;
        if (fsIndex < 0) fsIndex = 0;
        if (fsIndex >= fsImages.length) fsIndex = fsImages.length - 1;
        var img = document.getElementById('via-fs-img');
        var counter = document.getElementById('via-fs-counter');
        if (img) img.src = fsImages[fsIndex].src;
        if (counter) counter.textContent = (fsIndex + 1) + ' / ' + fsImages.length;
        fsZoomLevel = 1;
        if (img) img.style.transform = '';
        preloadAdjacent();
    }

    function preloadAdjacent() {
        // 清理旧预加载对象
        if (window.__viaPreloadImages) {
            window.__viaPreloadImages.forEach(function(img) { img.src = ''; });
        }
        window.__viaPreloadImages = [];
        // 预加载前后各一张
        var tmp;
        if (fsIndex < fsImages.length - 1) {
            tmp = new Image();
            tmp.src = fsImages[fsIndex + 1].src;
            window.__viaPreloadImages.push(tmp);
        }
        if (fsIndex > 0) {
            tmp = new Image();
            tmp.src = fsImages[fsIndex - 1].src;
            window.__viaPreloadImages.push(tmp);
        }
    }

    function saveCurrentFsImage() {
        if (fsImages[fsIndex]) {
            Android.onLongPressImage(fsImages[fsIndex].src);
        }
    }

    function shareCurrentFsImage() {
        if (fsImages[fsIndex]) {
            var shareArr = [fsImages[fsIndex].src];
            try { Android.shareImage(JSON.stringify(shareArr)); } catch(e) { toast('分享功能暂不可用'); }
        }
    }

/* ========== 事件绑定 ========== */
    function bindEvents() {
        panel.addEventListener('click', function(e) {
            var btn = e.target.closest('[data-action]');
            if (!btn) return;
            switch (btn.dataset.action) {
                case 'close': closePanel(); break;
                case 'rescan':
                    toast('扫描中...');
                    scanImages(); renderGrid(); updateStats();
                    hideToast();
                    if (allImages.length > 0) toast('共 ' + allImages.length + ' 张图片');
                    break;
                case 'download': downloadGroup(); break;
                case 'prev-group': prevGroup(); break;
                case 'next-group': nextGroup(); break;
            }
        });
        // 空白区域取消选中
        var gridWrapper = panel.querySelector('.via-grid-wrapper');
        if (gridWrapper) {
            gridWrapper.addEventListener('click', function(e) {
                if (e.target === gridWrapper || e.target.classList.contains('via-grid')) {
                    selectedIds.clear();
                    renderGrid();
                }
            });
        }
        // 左边缘侧滑返回网页（5.5）
        var edgeStartX = -1, edgeStartY = -1;
        panel.addEventListener('touchstart', function(e) {
            if (e.touches[0].clientX < 30) {
                edgeStartX = e.touches[0].clientX;
                edgeStartY = e.touches[0].clientY;
            }
        }, {passive: true});
        panel.addEventListener('touchmove', function(e) {
            if (edgeStartX >= 0) {
                var dx = e.touches[0].clientX - edgeStartX;
                var dy = e.touches[0].clientY - edgeStartY;
                if (dx > 60 && Math.abs(dx) > Math.abs(dy) * 1.5) {
                    edgeStartX = -1;
                    closePanel();
                }
            }
        }, {passive: true});
        panel.addEventListener('touchend', function() { edgeStartX = -1; }, {passive: true});

        // 过滤切换
        panel.addEventListener('click', function(e) {
            var fb = e.target.closest('.via-filter-btn');
            if (fb) {
                currentGroup = 0;
                window.__viaAutoGroup = -1;  // 切换标签后重新全选第一组
                setFilter(fb.dataset.filter);
            }
        });
        // 排序切换
        var sortSelect = document.getElementById('via-sort');
        if (sortSelect) {
            sortSelect.addEventListener('change', function() {
                currentSort = this.value;
                currentGroup = 0;
                window.__viaAutoGroup = -1;
                renderGrid();
            });
        }
        // 搜索输入（防抖 300ms）
        var searchInput = document.getElementById('via-search');
        if (searchInput) {
            var searchTimer = null;
            searchInput.addEventListener('input', function() {
                clearTimeout(searchTimer);
                searchTimer = setTimeout(function() {
                    searchQuery = searchInput.value.trim();
                    currentGroup = 0;
                    window.__viaAutoGroup = -1;
                    renderGrid();
                }, 300);
            });
        }
    }

    /* ========== 浮动按钮 ========== */
    let fab = null;
    function createFAB() {
        if (document.querySelector('.via-fab')) return;
        fab = document.createElement('div');
        fab.className = 'via-fab';
        fab.textContent = '🖼️';
        Object.assign(fab.style, {
            position: 'fixed', bottom: '20px', right: '20px',
            width: '48px', height: '48px',
            background: 'linear-gradient(135deg, #667eea, #764ba2)',
            borderRadius: '50%', display: 'flex', alignItems: 'center', justifyContent: 'center',
            fontSize: '22px', cursor: 'pointer', zIndex: '999980',
            boxShadow: '0 4px 16px rgba(102,126,234,0.5)',
            userSelect: 'none', WebkitTapHighlightColor: 'transparent',
        });
        fab.addEventListener('click', () => {
            if (panelOpen) { closePanel(); return; }
            scanImages();
            openPanel();
        });
        // 拖拽
        let drag = false, sx, sy, ox, oy;
        fab.addEventListener('touchstart', e => {
            const t = e.touches[0];
            sx = t.clientX; sy = t.clientY;
            ox = fab.offsetLeft; oy = fab.offsetTop;
            drag = false;
        }, {passive: true});
        fab.addEventListener('touchmove', e => {
            const t = e.touches[0];
            const dx = t.clientX - sx, dy = t.clientY - sy;
            if (Math.abs(dx) > 5 || Math.abs(dy) > 5) drag = true;
            fab.style.left = Math.max(0, Math.min(window.innerWidth - 48, ox + dx)) + 'px';
            fab.style.right = 'auto';
            fab.style.top = Math.max(0, Math.min(window.innerHeight - 48, oy + dy)) + 'px';
            fab.style.bottom = 'auto';
        }, {passive: true});
        fab.addEventListener('touchend', () => {
            if (!drag && panelOpen) closePanel();
            else if (!drag) { scanImages(); openPanel(); }
            drag = false;
        }, {passive: true});
        document.body.appendChild(fab);
    }

    /* ========== 样式 ========== */
    let styleInjected = false;
    function injectStyles() {
        if (styleInjected) return;
        styleInjected = true;
        const s = document.createElement('style');
        s.textContent = `
            @keyframes viaSlideUp { from{transform:translateY(60px);opacity:0} to{transform:translateY(0);opacity:1} }
            @keyframes viaFadeIn { from{opacity:0} to{opacity:1} }
            @keyframes viaToastShow { 0%{opacity:1;transform:translate(-50%,-50%) scale(1)} 80%{opacity:1} 100%{opacity:0} }

            .via-gallery-panel * { box-sizing:border-box; }

            .via-header { display:flex; justify-content:space-between; align-items:center; padding:10px 14px;
                background:#1A1A2E; flex-shrink:0; }
            .via-header-title { display:flex; align-items:center; gap:8px; font-weight:600; font-size:15px; color:#E6E6E6; }
            .via-header-actions { display:flex; gap:6px; }

            .via-btn { border:none; border-radius:10px; cursor:pointer; font-size:13px; font-weight:500;
                transition:all .2s ease; touch-action:manipulation; }
            .via-btn:active { transform:scale(0.96); opacity:.8; }
            .via-btn-sm { padding:6px 14px; background:rgba(255,255,255,0.08); color:#ccc; font-size:14px; line-height:1; }
            .via-btn-close { background:rgba(255,255,255,0.08); }
            .via-download-btn { flex:2; background:#7C8DFF; color:#fff; padding:12px; font-size:14px; border-radius:10px; font-weight:600; }
            .via-btn-secondary { flex:1; background:rgba(255,255,255,0.06); color:#aaa; padding:12px; font-size:14px; }
            .via-btn-primary { background:#7C8DFF; color:#fff; padding:8px 16px; font-size:13px; border-radius:10px; }

            .via-toolbar { padding:6px 10px 8px; flex-shrink:0; background:rgba(255,255,255,0.02); }
            .via-filter-group { display:flex; gap:6px; }
            .via-filter-btn { flex:1; padding:7px 4px; border:1px solid rgba(255,255,255,0.08); border-radius:6px;
                background:transparent; color:#999; font-size:12px; cursor:pointer; transition:background .1s; text-align:center; }
            .via-filter-btn.active { background:rgba(124,141,255,0.25); color:#7C8DFF; border-color:#7C8DFF; }
            .via-badge { display:inline-block; margin-left:4px; background:rgba(255,255,255,0.1); padding:1px 6px; border-radius:10px; font-size:11px; }
            .via-toolbar-row { display:flex; gap:6px; margin-top:6px; }
            .via-search-input { flex:1; background:rgba(255,255,255,0.08); border:1px solid rgba(255,255,255,0.1); border-radius:6px; color:#ccc; font-size:12px; padding:5px 8px; outline:none; }
            .via-search-input:focus { border-color:#7C8DFF; }
            .via-search-input::placeholder { color:#666; }
            .via-sort-select { background:rgba(255,255,255,0.08); border:1px solid rgba(255,255,255,0.1); border-radius:6px; color:#ccc; font-size:12px; padding:4px 6px; outline:none; cursor:pointer; }

            .via-grid-wrapper { flex:1; overflow:hidden; padding:4px; display:flex; flex-direction:column; }
            .via-grid { flex:1; display:grid; grid-template-columns:repeat(${CFG.gridColumns},1fr); gap:6px; }

            .via-grid-item { position:relative; border-radius:8px; overflow:hidden; background:rgba(255,255,255,0.03); touch-action:manipulation; }
            .via-thumb { width:100%; height:100%; display:flex; align-items:center; justify-content:center; overflow:hidden; background:rgba(255,255,255,0.02); }
            .via-thumb-img { width:100%; height:100%; object-fit:cover; display:block; }
            .via-thumb-err { background:#222; display:flex; align-items:center; justify-content:center; }

            .via-cb-wrap { position:absolute; top:4px; left:4px; z-index:2; width:24px; height:24px; cursor:pointer; }
            .via-cb { position:absolute; opacity:0; width:100%; height:100%; cursor:pointer; }
            .via-cb-mark { display:block; width:24px; height:24px; border:2px solid rgba(255,255,255,0.7);
                border-radius:6px; background:rgba(0,0,0,0.4); }
            .via-cb:checked+.via-cb-mark { background:#7C8DFF; border-color:#7C8DFF; }
            .via-cb:checked+.via-cb-mark::after { content:'✓'; display:block; color:#fff; font-size:14px; font-weight:bold; text-align:center; line-height:20px; }
            .via-thumb-err::after { content:'⚠️'; font-size:24px; }
            .via-thumb-err::after { content:'⚠️'; font-size:24px; }
            .via-thumb-ov { position:absolute; bottom:0; left:0; right:0; display:flex; justify-content:space-between;
                padding:2px 4px; background:linear-gradient(transparent,rgba(0,0,0,0.5)); pointer-events:none; }
            .via-thumb-badge { font-size:10px; padding:1px 5px; border-radius:4px; font-weight:600; }
            .via-thumb-badge.big { background:rgba(124,141,255,0.85); color:#fff; }
            .via-thumb-badge.small { background:rgba(176,176,176,0.85); color:#fff; }
            .via-thumb-dim { font-size:10px; color:rgba(255,255,255,0.85); background:rgba(0,0,0,0.35); padding:1px 5px; border-radius:4px; }

            .via-empty { display:flex; flex-direction:column; align-items:center; justify-content:center; padding:40px 20px; color:#555; height:100%; }
            .via-empty-icon { font-size:48px; margin-bottom:8px; }

            .via-footer { display:flex; gap:8px; padding:10px 12px; flex-shrink:0; border-top:1px solid rgba(255,255,255,0.05); background:rgba(0,0,0,0.2); }

            .via-btn-nav { flex:1; background:rgba(255,255,255,0.08); color:#ccc; padding:12px 8px; font-size:13px; border-radius:8px; border:none; cursor:pointer; transition:opacity .2s; }
            .via-progress { display:flex; align-items:center; gap:8px; padding:4px 12px; flex-shrink:0; background:rgba(0,0,0,0.2); }
            .via-progress-bar { flex:1; height:4px; background:rgba(255,255,255,0.1); border-radius:2px; overflow:hidden; }
            .via-progress-fill { height:100%; width:0%; background:#7C8DFF; border-radius:2px; transition:width .15s; }
            .via-progress-text { color:#aaa; font-size:11px; min-width:45px; text-align:right; }
            .via-btn-nav:active { opacity:.7; }
            .via-dl-badge { font-size:16px; margin-right:4px; }

            .via-grid-wrapper::-webkit-scrollbar { width:4px; }
            .via-grid-wrapper::-webkit-scrollbar-track { background:transparent; }
            .via-grid-wrapper::-webkit-scrollbar-thumb { background:rgba(255,255,255,0.2); border-radius:2px; }

            .via-fs-viewer { position:fixed;top:0;left:0;right:0;bottom:0;z-index:999995;display:flex;align-items:center;justify-content:center;animation:viaFadeIn 0.2s ease; }
            .via-fs-bg { position:absolute;top:0;left:0;right:0;bottom:0;background:rgba(0,0,0,0.92); }
            .via-fs-img { position:relative;max-width:94%;max-height:88%;object-fit:contain;transition:transform 0.1s;user-select:none;-webkit-user-select:none; }
            .via-fs-counter { position:absolute;top:12px;left:50%;transform:translateX(-50%);color:rgba(255,255,255,0.7);font-size:13px;background:rgba(0,0,0,0.5);padding:4px 14px;border-radius:14px; }
            .via-fs-toolbar { position:absolute;bottom:24px;left:50%;transform:translateX(-50%);display:flex;gap:10px; }
            .via-fs-btn { background:rgba(255,255,255,0.15);border:none;border-radius:20px;color:#fff;padding:8px 18px;font-size:14px;cursor:pointer;touch-action:manipulation; }
            .via-fs-btn:active { opacity:.7; }
            .via-fs-btn-close { background:rgba(255,80,80,0.3); }

            .via-toast { pointer-events:none; }
        `;
        document.head.appendChild(s);
    }

    /* ========== 工具函数 ========== */
    function escHtml(s) { if (!s) return ''; return s.replace(/&/g,'&amp;').replace(/"/g,'&quot;').replace(/</g,'&lt;').replace(/>/g,'&gt;'); }

    /* ========== 初始化 ========== */

    function init() {
        // ── 读取用户配置 ──
        if (window.__viaConfig) {
            if (window.__viaConfig.bigThreshold) {
                CFG.bigThreshold = window.__viaConfig.bigThreshold;
            }
            if (window.__viaConfig.bigOnly) {
                currentFilter = 'big';
            }
        }

        // ── 页面切换清理：每次重新注入都重置图片缓存，杜绝跨页残留 ──
        allImages = [];
        selectedIds.clear();
        pageUrl = location.href;

        // 处理页面加载过程中提前拦截的 XHR/Fetch 数据
        try {
            if (window.__viaEarly) {
                if (window.__viaEarly.xhr) {
                    window.__viaEarly.xhr.forEach(function(d) { processResponse(d.text, d.url); });
                    window.__viaEarly.xhr = [];
                }
                if (window.__viaEarly.fetch) {
                    window.__viaEarly.fetch.forEach(function(d) { processResponse(d.text, d.url); });
                    window.__viaEarly.fetch = [];
                }
            }
        } catch(e) {}
        // 拦截 XHR / Fetch（带防重复标记，确保只安装一次）
        setupInterceptors();

        // MutationObserver 监控 DOM 变化
        setupMutationObserver();

        // 定时扫描
        startPeriodicScan();

        // 不创建浮动按钮，长按图片 → 看图模式
        // createFAB();

        // 监听 popstate 路由变化（SPA 单页应用），自动重置图片列表
        window.addEventListener('popstate', function() {
            if (location.href !== pageUrl) {
                pageUrl = location.href;
                allImages = [];
                selectedIds.clear();
                downloadedIds.clear();
            }
        });

        // 初始扫描（页加载完等 1s 等动态内容渲染，后续由 MutationObserver + 定时轮询接管）
        setTimeout(() => {
            scanImages();
        }, 1000);
    }

    // 页面完全加载后启动
    if (document.readyState === 'complete') {
        init();
    } else {
        window.addEventListener('load', init);
    }

    // 暴露到全局方便调试
    window.__viaGallery = { scanImages, allImages, selectedIds, openPanel, closePanel, updateProgress, toast, hideToast };
})();
