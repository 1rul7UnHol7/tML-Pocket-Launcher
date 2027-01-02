/**
 * tML Pocket Launcher — Interactive Visual Architecture Explorer
 * High-FPS SVG knowledge graph engine tailored for GitHub Pages.
 *
 * Performance & Liquid Glass guarantees:
 *  - Zero SVG <feDropShadow> filters (avoids per-frame offscreen blur rasterization)
 *  - rAF-coalesced GPU transform (translate3d + scale) during pan & zoom
 *  - Paint containment on canvas stage; lensing="off" on large canvas host
 *  - Full-screen immersive explorer with floating <liquid-glass> HUD & collapsible inspector
 */

const REPO_BASE = 'https://github.com/Infer2/tML-Pocket-Launcher';
const LANG_KEY = 'tml-pocket-launcher.website.language';

const { UI_STRINGS, LAYERS, EDGE_TYPES, NODES, VIEWS, TOUR_STEPS } =
    JSON.parse(document.getElementById('architecture-data').textContent);

const NODE_W = 248;
const NODE_H = 82;

(() => {
    const svg = document.getElementById('arch-svg');
    const stage = document.getElementById('arch-stage');
    const explorerRoot = document.getElementById('arch-explorer-root');
    if (!svg || !stage || !explorerRoot) return;

    const state = {
        lang: detectInitialLang(),
        view: 'full',
        selectedNode: 'native-jni',
        search: '',
        activeLayers: new Set(Object.keys(LAYERS)),
        activeEdges: new Set(Object.keys(EDGE_TYPES)),
        tx: 0,
        ty: 0,
        scale: 1,
        dragging: false,
        movedDuringDrag: false,
        dragStart: { x: 0, y: 0, tx: 0, ty: 0 },
        tourIndex: -1,
        fullscreen: false,
        inspectorOpen: true,
        transformRaf: 0,
        needsZoomText: false,
    };

    // Cached viewport <g> ref for zero-lookup 120fps transforms
    let viewportEl = null;

    applyHashParams();

    // DOM refs
    const viewButtons = [...document.querySelectorAll('[data-arch-view]')];
    const viewLens = document.querySelector('.arch-tab-lens');
    const viewBar = document.querySelector('.arch-view-tabs');
    const searchInput = document.getElementById('arch-search');
    const layerBar = document.getElementById('arch-layer-filters');
    const edgeBar = document.getElementById('arch-edge-filters');
    const inspector = document.getElementById('arch-inspector-body');
    const inspectorHost = document.getElementById('arch-inspector-host');
    const inspectorToggleBtn = document.getElementById('arch-inspector-toggle');
    const viewHeading = document.getElementById('arch-view-heading');
    const viewSub = document.getElementById('arch-view-sub');
    const zoomReadout = document.getElementById('arch-zoom-readout');
    const hintText = document.getElementById('arch-hint-text');
    const langToggle = document.getElementById('arch-lang-toggle');
    const tourCard = document.getElementById('arch-tour-bar');
    const tourStepTitle = document.getElementById('arch-tour-title');
    const tourStepBody = document.getElementById('arch-tour-body');
    const tourCounter = document.getElementById('arch-tour-counter');
    const tourPrevBtn = document.getElementById('arch-tour-prev');
    const tourNextBtn = document.getElementById('arch-tour-next');
    const tourCloseBtn = document.getElementById('arch-tour-close');
    const startTourBtn = document.getElementById('arch-start-tour');
    const heroTourBtn = document.getElementById('hero-start-tour');
    const heroFsBtn = document.getElementById('hero-open-fullscreen');
    const fsToggleBtns = [...document.querySelectorAll('[data-toggle-fullscreen]')];
    const nativeFsBtn = document.getElementById('arch-native-fs');
    const copyLinkBtn = document.getElementById('arch-copy-link');

    function detectInitialLang() {
        const params = new URLSearchParams(location.search);
        const q = params.get('lang');
        if (q === 'zh' || q === 'zh-CN') return 'zh';
        if (q === 'en') return 'en';
        try {
            const saved = localStorage.getItem(LANG_KEY);
            if (saved?.toLowerCase().startsWith('zh')) return 'zh';
            if (saved?.toLowerCase().startsWith('en')) return 'en';
        } catch {
            // Storage unavailable
        }
        return 'en';
    }

    function applyHashParams() {
        const raw = location.hash.replace(/^#/, '');
        if (!raw || !raw.includes('=')) return;
        const params = new URLSearchParams(raw);
        const v = params.get('view');
        const n = params.get('node');
        if (v && VIEWS[v]) state.view = v;
        if (n && NODES[n]) state.selectedNode = n;
    }

    function updateHash() {
        const next = `#view=${encodeURIComponent(state.view)}${state.selectedNode ? `&node=${encodeURIComponent(state.selectedNode)}` : ''}`;
        if (location.hash !== next) {
            history.replaceState(null, '', `${location.pathname}${location.search}${next}`);
        }
    }

    function isDark() {
        return document.documentElement.getAttribute('data-theme') === 'dark';
    }

    function t(key) {
        return UI_STRINGS[state.lang][key] ?? UI_STRINGS.en[key] ?? key;
    }

    function l(obj) {
        if (!obj) return '';
        if (typeof obj === 'string') return obj;
        return obj[state.lang] ?? obj.en ?? '';
    }

    function applyTranslations() {
        document.documentElement.lang = state.lang === 'zh' ? 'zh-CN' : 'en';
        document.title = t('pageTitle');
        document.querySelectorAll('[data-i18n]').forEach(el => {
            const key = el.dataset.i18n;
            if (key && UI_STRINGS[state.lang][key]) {
                el.textContent = UI_STRINGS[state.lang][key];
            }
        });
        document.querySelectorAll('[data-i18n-placeholder]').forEach(el => {
            const key = el.dataset.i18nPlaceholder;
            if (key && UI_STRINGS[state.lang][key]) {
                el.setAttribute('placeholder', UI_STRINGS[state.lang][key]);
            }
        });
        const homeHref = state.lang === 'zh' ? './zh-CN.html' : './index.html';
        document.querySelectorAll('[data-home-link]').forEach(a => a.setAttribute('href', homeHref));
        if (langToggle) {
            langToggle.textContent = t('langSwitch');
        }
        updateFullscreenButtons();
        renderLayerFilters();
        renderEdgeFilters();
        renderGraph();
        renderInspector();
        renderTourBar();
        requestAnimationFrame(() => moveViewLens(getActiveViewBtn()));
    }

    function updateFullscreenButtons() {
        for (const btn of fsToggleBtns) {
            const labelEl = btn.querySelector('[data-fs-label]');
            if (labelEl) {
                labelEl.textContent = state.fullscreen ? t('btnExitFullscreen') : t('btnFullscreen');
            }
            btn.setAttribute('aria-pressed', String(state.fullscreen));
        }
        if (hintText) {
            hintText.textContent = state.fullscreen ? t('hintFs') : t('hintNav');
        }
        if (inspectorHost) {
            inspectorHost.hidden = state.fullscreen && !state.inspectorOpen;
        }
        if (inspectorToggleBtn) {
            inspectorToggleBtn.setAttribute('aria-pressed', String(state.inspectorOpen));
        }
    }

    function setFullscreen(enabled) {
        if (state.fullscreen === enabled) return;
        state.fullscreen = enabled;
        document.body.classList.toggle('arch-is-fullscreen', enabled);
        explorerRoot.classList.toggle('is-fullscreen', enabled);
        if (!enabled && document.fullscreenElement) {
            document.exitFullscreen?.().catch(() => {});
        }
        updateFullscreenButtons();
        requestAnimationFrame(() => {
            moveViewLens(getActiveViewBtn());
            fitToView();
        });
    }

    function getActiveViewBtn() {
        return viewButtons.find(b => b.dataset.archView === state.view) ?? viewButtons[0];
    }

    function moveViewLens(btn) {
        if (!viewLens || !viewBar || !btn || viewBar.offsetParent === null) return;
        const barRect = viewBar.getBoundingClientRect();
        const rect = btn.getBoundingClientRect();
        viewLens.style.width = `${rect.width}px`;
        viewLens.style.transform = `translate3d(${rect.left - barRect.left}px, 0, 0)`;
    }

    function renderLayerFilters() {
        if (!layerBar) return;
        const dark = isDark();
        const view = VIEWS[state.view];
        const presentLayers = new Set(Object.keys(view.positions).map(id => NODES[id].layer));
        const allSelected = [...presentLayers].every(id => state.activeLayers.has(id));

        const pills = [
            `<button type="button" class="arch-chip${allSelected ? ' is-on' : ''}" data-layer-all="true">${escapeHtml(t('allLayers'))}</button>`,
        ];
        for (const layerId of Object.keys(LAYERS)) {
            if (!presentLayers.has(layerId)) continue;
            const layer = LAYERS[layerId];
            const on = state.activeLayers.has(layerId);
            const dotColor = dark ? layer.color.dark : layer.color.light;
            pills.push(
                `<button type="button" class="arch-chip${on ? ' is-on' : ''}" data-layer-id="${layerId}" style="--chip-dot:${dotColor}">
                    <span class="arch-chip-dot" aria-hidden="true"></span>
                    <span>${escapeHtml(l(layer.name))}</span>
                </button>`
            );
        }
        layerBar.innerHTML = pills.join('');
    }

    function renderEdgeFilters() {
        if (!edgeBar) return;
        const dark = isDark();
        const items = [`<span class="arch-edge-heading">${escapeHtml(t('edgeLabel'))}</span>`];
        for (const et of Object.values(EDGE_TYPES)) {
            const on = state.activeEdges.has(et.id);
            const color = dark ? et.color.dark : et.color.light;
            items.push(
                `<button type="button" class="arch-edge-pill${on ? ' is-on' : ''}" data-edge-id="${et.id}" aria-pressed="${on}">
                    <svg width="22" height="10" viewBox="0 0 22 10" aria-hidden="true">
                        <line x1="1" y1="5" x2="18" y2="5" stroke="${color}" stroke-width="2.2" ${et.dash ? `stroke-dasharray="${et.dash}"` : ''} stroke-linecap="round"/>
                        <path d="M15 2 L20 5 L15 8" fill="none" stroke="${color}" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/>
                    </svg>
                    <span>${escapeHtml(l(et.label))}</span>
                </button>`
            );
        }
        edgeBar.innerHTML = items.join('');
    }

    function computeEdgePath(fromPos, toPos) {
        const fx = fromPos.x + NODE_W / 2;
        const fy = fromPos.y + NODE_H / 2;
        const tx = toPos.x + NODE_W / 2;
        const ty = toPos.y + NODE_H / 2;
        const dx = tx - fx;
        const dy = ty - fy;

        let x1, y1, x2, y2, c1x, c1y, c2x, c2y;

        if (Math.abs(dy) >= Math.abs(dx) * 0.55) {
            const down = dy >= 0;
            x1 = fx;
            y1 = down ? fromPos.y + NODE_H : fromPos.y;
            x2 = tx;
            y2 = down ? toPos.y - 6 : toPos.y + NODE_H + 6;
            const curve = Math.max(38, Math.abs(y2 - y1) * 0.46);
            c1x = x1;
            c1y = down ? y1 + curve : y1 - curve;
            c2x = x2;
            c2y = down ? y2 - curve : y2 + curve;
        } else {
            const right = dx >= 0;
            x1 = right ? fromPos.x + NODE_W : fromPos.x;
            y1 = fy;
            x2 = right ? toPos.x - 6 : toPos.x + NODE_W + 6;
            y2 = ty;
            const curve = Math.max(34, Math.abs(x2 - x1) * 0.44);
            c1x = right ? x1 + curve : x1 - curve;
            c1y = y1;
            c2x = right ? x2 - curve : x2 + curve;
            c2y = y2;
        }

        const midX = 0.125 * x1 + 0.375 * c1x + 0.375 * c2x + 0.125 * x2;
        const midY = 0.125 * y1 + 0.375 * c1y + 0.375 * c2y + 0.125 * y2;
        return {
            d: `M ${x1.toFixed(1)} ${y1.toFixed(1)} C ${c1x.toFixed(1)} ${c1y.toFixed(1)}, ${c2x.toFixed(1)} ${c2y.toFixed(1)}, ${x2.toFixed(1)} ${y2.toFixed(1)}`,
            midX,
            midY,
        };
    }

    function matchesSearch(node) {
        const q = state.search.trim().toLowerCase();
        if (!q) return true;
        const hay = [
            node.id,
            node.badge,
            node.title.en,
            node.title.zh,
            node.subtitle.en,
            node.subtitle.zh,
            node.summary.en,
            node.summary.zh,
            ...node.paths,
            ...node.contracts.en,
            ...node.contracts.zh,
        ]
            .join(' ')
            .toLowerCase();
        return hay.includes(q);
    }

    function renderGraph() {
        const view = VIEWS[state.view];
        const dark = isDark();
        if (viewHeading) viewHeading.textContent = l(view.title);
        if (viewSub) viewSub.textContent = l(view.subtitle);

        if (state.selectedNode && !view.positions[state.selectedNode]) {
            state.selectedNode = Object.keys(view.positions)[0] ?? null;
        }

        const connectedNodes = new Set();
        const connectedEdges = new Set();
        if (state.selectedNode) {
            connectedNodes.add(state.selectedNode);
            view.edges.forEach((edge, idx) => {
                if (!state.activeEdges.has(edge.type)) return;
                if (edge.from === state.selectedNode || edge.to === state.selectedNode) {
                    connectedEdges.add(idx);
                    connectedNodes.add(edge.from);
                    connectedNodes.add(edge.to);
                }
            });
        }

        const hasSearch = state.search.trim().length > 0;
        const cardFill = dark ? '#131b2c' : '#ffffff';
        const cardSelectedFill = dark ? '#19253e' : '#ffffff';
        const cardShadowFill = dark ? 'rgba(0, 0, 0, 0.34)' : 'rgba(15, 29, 54, 0.08)';
        const textPrimary = dark ? '#f1f5fb' : '#111827';
        const textMuted = dark ? '#9fb0cb' : '#52627a';
        const labelBg = dark ? '#0d1422' : '#f7faff';

        const markers = Object.values(EDGE_TYPES)
            .map(et => {
                const c = dark ? et.color.dark : et.color.light;
                return `<marker id="arrow-${et.id}" viewBox="0 0 10 10" refX="7.5" refY="5" markerWidth="6.5" markerHeight="6.5" orient="auto-start-reverse">
                    <path d="M 1 1.5 L 8.5 5 L 1 8.5 z" fill="${c}"/>
                </marker>`;
            })
            .join('');

        const lanesHtml = view.swimlanes
            .map(lane => {
                const meta = LAYERS[lane.layer];
                const visible = state.activeLayers.has(lane.layer);
                const fill = dark ? meta.bg.dark : meta.bg.light;
                const stroke = dark ? meta.border.dark : meta.border.light;
                const accent = dark ? meta.color.dark : meta.color.light;
                return `<g class="arch-lane${visible ? '' : ' is-dim'}" data-lane="${lane.layer}" pointer-events="none">
                    <rect x="20" y="${lane.y}" width="${view.width - 40}" height="${lane.h}" rx="20" fill="${fill}" stroke="${stroke}" stroke-width="1.2"/>
                    <rect x="34" y="${lane.y + 12}" width="6" height="14" rx="3" fill="${accent}"/>
                    <text x="48" y="${lane.y + 23}" fill="${accent}" font-size="11.5" font-weight="700" font-family="var(--font-mono)" letter-spacing="0.04em">${escapeHtml(l(meta.name).toUpperCase())}</text>
                </g>`;
            })
            .join('');

        const showDenseLabels = view.id !== 'system' && view.id !== 'full';

        const edgesHtml = view.edges
            .map((edge, idx) => {
                if (!state.activeEdges.has(edge.type)) return '';
                const fromPos = view.positions[edge.from];
                const toPos = view.positions[edge.to];
                if (!fromPos || !toPos) return '';
                const fromNode = NODES[edge.from];
                const toNode = NODES[edge.to];
                const layerActive = state.activeLayers.has(fromNode.layer) && state.activeLayers.has(toNode.layer);
                const et = EDGE_TYPES[edge.type];
                const color = dark ? et.color.dark : et.color.light;
                const geom = computeEdgePath(fromPos, toPos);
                const isSelectedEdge = state.selectedNode && connectedEdges.has(idx);
                const isDim = !layerActive || (state.selectedNode && !isSelectedEdge);
                const edgeLabel = edge.label ? l(edge.label) : '';
                const showLabel = edgeLabel && (isSelectedEdge || (!state.selectedNode && showDenseLabels));
                const labelW = showLabel ? Math.max(58, edgeLabel.length * 6.8 + 16) : 0;

                return `<g class="arch-edge${isSelectedEdge ? ' is-highlighted' : ''}${isDim ? ' is-dim' : ''}" data-edge-type="${edge.type}" pointer-events="none">
                    <path d="${geom.d}" fill="none" stroke="${color}" stroke-width="${isSelectedEdge ? 2.6 : 1.65}" ${et.dash ? `stroke-dasharray="${et.dash}"` : ''} marker-end="url(#arrow-${et.id})" stroke-linecap="round"/>
                    ${
                        showLabel
                            ? `<g transform="translate(${geom.midX.toFixed(1)}, ${geom.midY.toFixed(1)})">
                                <rect x="${(-labelW / 2).toFixed(1)}" y="-10" width="${labelW.toFixed(1)}" height="20" rx="10" fill="${labelBg}" stroke="${color}" stroke-opacity="0.42" stroke-width="1"/>
                                <text x="0" y="3.5" text-anchor="middle" fill="${textPrimary}" font-size="10.2" font-weight="600" font-family="var(--font-mono)">${escapeHtml(edgeLabel)}</text>
                            </g>`
                            : ''
                    }
                </g>`;
            })
            .join('');

        const nodesHtml = Object.entries(view.positions)
            .map(([id, pos]) => {
                const node = NODES[id];
                const layer = LAYERS[node.layer];
                const accent = dark ? layer.color.dark : layer.color.light;
                const border = dark ? layer.border.dark : layer.border.light;
                const isSelected = state.selectedNode === id;
                const isNeighbor = state.selectedNode && connectedNodes.has(id);
                const layerOn = state.activeLayers.has(node.layer);
                const searchHit = matchesSearch(node);
                const isDim = !layerOn || (hasSearch && !searchHit) || (state.selectedNode && !isNeighbor);
                const badgeText = node.badge;
                const badgeW = Math.max(54, badgeText.length * 6.4 + 14);

                return `<g class="arch-node${isSelected ? ' is-selected' : ''}${isDim ? ' is-dim' : ''}${hasSearch && searchHit ? ' is-match' : ''}"
                    data-node-id="${id}"
                    tabindex="0"
                    role="button"
                    aria-label="${escapeHtml(l(node.title))}"
                    transform="translate(${pos.x}, ${pos.y})">
                    <rect x="0" y="4" width="${NODE_W}" height="${NODE_H}" rx="16" fill="${cardShadowFill}" pointer-events="none"/>
                    ${
                        isSelected
                            ? `<rect x="-5" y="-5" width="${NODE_W + 10}" height="${NODE_H + 10}" rx="20" fill="none" stroke="${accent}" stroke-width="2.2" stroke-opacity="0.72" pointer-events="none"/>`
                            : ''
                    }
                    <rect class="arch-node-bg" x="0" y="0" width="${NODE_W}" height="${NODE_H}" rx="16"
                        fill="${isSelected ? cardSelectedFill : cardFill}"
                        stroke="${isSelected ? accent : border}"
                        stroke-width="${isSelected ? 2 : 1.35}"/>
                    <rect x="0" y="14" width="4.5" height="${NODE_H - 28}" rx="2.25" fill="${accent}" pointer-events="none"/>
                    <rect x="14" y="11" width="${badgeW}" height="18" rx="9" fill="${accent}" fill-opacity="${dark ? 0.20 : 0.13}" pointer-events="none"/>
                    <text x="${14 + badgeW / 2}" y="23.5" text-anchor="middle" fill="${accent}" font-size="9.8" font-weight="700" font-family="var(--font-mono)" pointer-events="none">${escapeHtml(badgeText)}</text>
                    <text x="14" y="48" fill="${textPrimary}" font-size="13.2" font-weight="720" font-family="var(--font-sans)" pointer-events="none">${escapeHtml(truncate(l(node.title), 26))}</text>
                    <text x="14" y="66.5" fill="${textMuted}" font-size="10.8" font-weight="500" font-family="var(--font-mono)" pointer-events="none">${escapeHtml(truncate(l(node.subtitle), 32))}</text>
                </g>`;
            })
            .join('');

        // Zero SVG Gaussian blur filters — crisp vector cards composite at 60/120fps!
        svg.innerHTML = `
            <defs>${markers}</defs>
            <g id="arch-viewport">
                <g class="arch-lanes">${lanesHtml}</g>
                <g class="arch-edges">${edgesHtml}</g>
                <g class="arch-nodes">${nodesHtml}</g>
            </g>
        `;

        viewportEl = svg.querySelector('#arch-viewport');
        applyTransformNow(true);
    }

    function applyTransformNow(updateZoomText = false) {
        if (viewportEl) {
            viewportEl.style.transform = `translate3d(${state.tx.toFixed(1)}px, ${state.ty.toFixed(1)}px, 0) scale(${state.scale.toFixed(4)})`;
        }
        if (updateZoomText && zoomReadout) {
            zoomReadout.textContent = `${Math.round(state.scale * 100)}%`;
        }
    }

    function scheduleTransform(updateZoomText = false) {
        if (updateZoomText) state.needsZoomText = true;
        if (state.transformRaf) return;
        state.transformRaf = requestAnimationFrame(() => {
            state.transformRaf = 0;
            applyTransformNow(state.needsZoomText);
            state.needsZoomText = false;
        });
    }

    function fitToView(padding = 28) {
        const view = VIEWS[state.view];
        const rect = stage.getBoundingClientRect();
        if (!rect.width || !rect.height) return;
        const padTop = state.fullscreen ? 84 : padding;
        const padBottom = state.fullscreen ? 68 : padding;
        const padRight = state.fullscreen && state.inspectorOpen && rect.width > 960 ? 390 : padding;
        const availW = Math.max(240, rect.width - padding - padRight);
        const availH = Math.max(200, rect.height - padTop - padBottom);
        const scaleX = availW / view.width;
        const scaleY = availH / view.height;
        state.scale = clamp(Math.min(scaleX, scaleY, 1.15), 0.30, 1.45);
        state.tx = padding + (availW - view.width * state.scale) / 2;
        state.ty = padTop + (availH - view.height * state.scale) / 2;
        applyTransformNow(true);
    }

    function centerOnNode(nodeId, targetScale) {
        const view = VIEWS[state.view];
        const pos = view.positions[nodeId];
        if (!pos) return;
        const rect = stage.getBoundingClientRect();
        if (!rect.width || !rect.height) return;
        if (targetScale) {
            state.scale = clamp(targetScale, 0.45, 1.5);
        }
        const cx = pos.x + NODE_W / 2;
        const cy = pos.y + NODE_H / 2;
        const offsetX = state.fullscreen && state.inspectorOpen && rect.width > 960 ? -170 : 0;
        state.tx = rect.width / 2 + offsetX - cx * state.scale;
        state.ty = rect.height / 2 - cy * state.scale;
        applyTransformNow(true);
    }

    function renderInspector() {
        if (!inspector) return;
        const node = state.selectedNode ? NODES[state.selectedNode] : null;
        if (!node) {
            inspector.innerHTML = `
                <div class="arch-inspector-empty">
                    <h3>${escapeHtml(t('inspectorEmptyTitle'))}</h3>
                    <p>${escapeHtml(t('inspectorEmptyDesc'))}</p>
                </div>`;
            return;
        }

        const dark = isDark();
        const layer = LAYERS[node.layer];
        const accent = dark ? layer.color.dark : layer.color.light;
        const view = VIEWS[state.view];
        const inbound = view.edges.filter(e => e.to === node.id);
        const outbound = view.edges.filter(e => e.from === node.id);

        const renderDepList = (edges, key) => {
            if (!edges.length) return `<p class="arch-empty-note">${escapeHtml(t('inspectorNone'))}</p>`;
            return `<div class="arch-dep-list">${edges
                .map(edge => {
                    const target = NODES[edge[key]];
                    const et = EDGE_TYPES[edge.type];
                    const etColor = dark ? et.color.dark : et.color.light;
                    return `<button type="button" class="arch-dep-chip" data-jump-node="${target.id}" title="${escapeHtml(t('inspectorJump'))}">
                        <span class="arch-dep-dot" style="background:${etColor}" aria-hidden="true"></span>
                        <span class="arch-dep-name">${escapeHtml(l(target.title))}</span>
                        <span class="arch-dep-rel">${escapeHtml(edge.label ? l(edge.label) : l(et.label))}</span>
                    </button>`;
                })
                .join('')}</div>`;
        };

        const pathsHtml = node.paths
            .map(p => {
                const isFile = p.includes('.');
                const url = `${REPO_BASE}/${isFile ? 'blob' : 'tree'}/main/${p}`;
                return `<a class="arch-path-link" href="${url}" target="_blank" rel="noopener noreferrer">
                    <code>${escapeHtml(p)}</code>
                    <span aria-hidden="true">↗</span>
                </a>`;
            })
            .join('');

        const contractsHtml = (node.contracts[state.lang] ?? node.contracts.en)
            .map(c => `<li>${escapeHtml(c)}</li>`)
            .join('');

        inspector.innerHTML = `
            <div class="arch-inspector-head">
                <div class="arch-inspector-badges">
                    <span class="arch-layer-pill" style="--pill-color:${accent}">
                        <span class="arch-chip-dot" aria-hidden="true"></span>
                        ${escapeHtml(l(layer.name))}
                    </span>
                    <span class="arch-tech-pill">${escapeHtml(node.badge)}</span>
                </div>
                <h3>${escapeHtml(l(node.title))}</h3>
                <p class="arch-inspector-sub">${escapeHtml(l(node.subtitle))}</p>
            </div>

            <p class="arch-inspector-summary">${escapeHtml(l(node.summary))}</p>

            <div class="arch-inspector-section">
                <h4>${escapeHtml(t('inspectorContracts'))}</h4>
                <ul class="arch-contract-list">${contractsHtml}</ul>
            </div>

            <div class="arch-inspector-section">
                <h4>${escapeHtml(t('inspectorPaths'))}</h4>
                <div class="arch-path-list">${pathsHtml}</div>
            </div>

            <div class="arch-inspector-section">
                <h4>${escapeHtml(t('inspectorInbound'))} (${inbound.length})</h4>
                ${renderDepList(inbound, 'from')}
            </div>

            <div class="arch-inspector-section">
                <h4>${escapeHtml(t('inspectorOutbound'))} (${outbound.length})</h4>
                ${renderDepList(outbound, 'to')}
            </div>
        `;
    }

    function renderTourBar() {
        if (!tourCard) return;
        if (state.tourIndex < 0 || state.tourIndex >= TOUR_STEPS.length) {
            tourCard.hidden = true;
            return;
        }
        const step = TOUR_STEPS[state.tourIndex];
        tourCard.hidden = false;
        if (tourStepTitle) tourStepTitle.textContent = l(step.title);
        if (tourStepBody) tourStepBody.textContent = l(step.body);
        if (tourCounter) tourCounter.textContent = `${state.tourIndex + 1} / ${TOUR_STEPS.length}`;
        if (tourPrevBtn) tourPrevBtn.disabled = state.tourIndex === 0;
        if (tourNextBtn) {
            tourNextBtn.textContent =
                state.tourIndex === TOUR_STEPS.length - 1 ? t('tourFinish') : t('tourNext');
        }
    }

    function goToTourStep(index) {
        if (index < 0 || index >= TOUR_STEPS.length) {
            state.tourIndex = -1;
            renderTourBar();
            return;
        }
        state.tourIndex = index;
        const step = TOUR_STEPS[index];
        if (state.view !== step.view) {
            setView(step.view, false);
        }
        state.selectedNode = step.node;
        state.activeLayers = new Set(Object.keys(LAYERS));
        if (state.fullscreen) {
            state.inspectorOpen = true;
            updateFullscreenButtons();
        }
        renderLayerFilters();
        renderGraph();
        renderInspector();
        renderTourBar();
        centerOnNode(step.node, Math.max(state.scale, 0.92));
        updateHash();
    }

    function setView(viewId, shouldFit = true) {
        if (!VIEWS[viewId]) return;
        state.view = viewId;
        state.activeLayers = new Set(Object.keys(LAYERS));
        for (const btn of viewButtons) {
            const active = btn.dataset.archView === viewId;
            btn.setAttribute('aria-pressed', String(active));
        }
        moveViewLens(getActiveViewBtn());
        renderLayerFilters();
        renderGraph();
        if (shouldFit) fitToView();
        renderInspector();
        updateHash();
    }

    function exportCurrentSvg() {
        const view = VIEWS[state.view];
        const dark = isDark();
        const clone = svg.cloneNode(true);
        const vp = clone.querySelector('#arch-viewport');
        if (vp) {
            vp.removeAttribute('style');
            vp.setAttribute('transform', 'translate(0, 0) scale(1)');
        }
        clone.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
        clone.setAttribute('viewBox', `0 0 ${view.width} ${view.height}`);
        clone.setAttribute('width', String(view.width));
        clone.setAttribute('height', String(view.height));

        const bg = document.createElementNS('http://www.w3.org/2000/svg', 'rect');
        bg.setAttribute('width', String(view.width));
        bg.setAttribute('height', String(view.height));
        bg.setAttribute('rx', '24');
        bg.setAttribute('fill', dark ? '#0a0f1a' : '#edf2f8');
        clone.insertBefore(bg, clone.firstChild);

        const styleEl = document.createElementNS('http://www.w3.org/2000/svg', 'style');
        styleEl.textContent = `
            :root {
                --font-sans: "Inter", -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", sans-serif;
                --font-mono: "JetBrains Mono", ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
            }
            .is-dim { opacity: 0.22; }
        `;
        clone.insertBefore(styleEl, clone.firstChild);

        const serialized = new XMLSerializer().serializeToString(clone);
        const blob = new Blob([serialized], { type: 'image/svg+xml;charset=utf-8' });
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = `tml-pocket-architecture-${state.view}-${dark ? 'dark' : 'light'}.svg`;
        document.body.appendChild(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    }

    // Event bindings
    for (const btn of viewButtons) {
        btn.addEventListener('click', () => {
            state.tourIndex = -1;
            renderTourBar();
            setView(btn.dataset.archView, true);
        });
    }

    for (const btn of fsToggleBtns) {
        btn.addEventListener('click', () => setFullscreen(!state.fullscreen));
    }

    heroFsBtn?.addEventListener('click', () => {
        setView('full', false);
        setFullscreen(true);
    });

    nativeFsBtn?.addEventListener('click', () => {
        if (!document.fullscreenElement) {
            if (!state.fullscreen) setFullscreen(true);
            document.documentElement.requestFullscreen?.().catch(() => {});
        } else {
            document.exitFullscreen?.().catch(() => {});
        }
    });

    inspectorToggleBtn?.addEventListener('click', () => {
        state.inspectorOpen = !state.inspectorOpen;
        updateFullscreenButtons();
    });

    searchInput?.addEventListener('input', () => {
        state.search = searchInput.value;
        renderGraph();
    });

    searchInput?.addEventListener('keydown', e => {
        if (e.key !== 'Enter') return;
        const view = VIEWS[state.view];
        const firstMatch = Object.keys(view.positions).find(id => matchesSearch(NODES[id]));
        if (firstMatch) {
            state.selectedNode = firstMatch;
            if (state.fullscreen) {
                state.inspectorOpen = true;
                updateFullscreenButtons();
            }
            renderGraph();
            renderInspector();
            centerOnNode(firstMatch, Math.max(state.scale, 0.95));
            updateHash();
        }
    });

    layerBar?.addEventListener('click', e => {
        const allBtn = e.target.closest('[data-layer-all]');
        if (allBtn) {
            state.activeLayers = new Set(Object.keys(LAYERS));
            renderLayerFilters();
            renderGraph();
            return;
        }
        const btn = e.target.closest('[data-layer-id]');
        if (!btn) return;
        const id = btn.dataset.layerId;
        if (state.activeLayers.has(id) && state.activeLayers.size > 1) {
            state.activeLayers.delete(id);
        } else {
            state.activeLayers.add(id);
        }
        renderLayerFilters();
        renderGraph();
    });

    edgeBar?.addEventListener('click', e => {
        const btn = e.target.closest('[data-edge-id]');
        if (!btn) return;
        const id = btn.dataset.edgeId;
        if (state.activeEdges.has(id) && state.activeEdges.size > 1) {
            state.activeEdges.delete(id);
        } else {
            state.activeEdges.add(id);
        }
        renderEdgeFilters();
        renderGraph();
    });

    svg.addEventListener('click', e => {
        const nodeEl = e.target.closest('[data-node-id]');
        if (nodeEl) {
            const id = nodeEl.dataset.nodeId;
            state.selectedNode = state.selectedNode === id ? null : id;
            if (state.fullscreen && state.selectedNode) {
                state.inspectorOpen = true;
                updateFullscreenButtons();
            }
            renderGraph();
            renderInspector();
            updateHash();
            return;
        }
        if (!state.movedDuringDrag) {
            state.selectedNode = null;
            renderGraph();
            renderInspector();
            updateHash();
        }
    });

    svg.addEventListener('keydown', e => {
        const nodeEl = e.target.closest('[data-node-id]');
        if (!nodeEl) return;
        if (e.key === 'Enter' || e.key === ' ') {
            e.preventDefault();
            state.selectedNode = nodeEl.dataset.nodeId;
            renderGraph();
            renderInspector();
            updateHash();
        }
    });

    inspector?.addEventListener('click', e => {
        const jumpBtn = e.target.closest('[data-jump-node]');
        if (!jumpBtn) return;
        const targetId = jumpBtn.dataset.jumpNode;
        if (!NODES[targetId]) return;
        state.selectedNode = targetId;
        renderGraph();
        renderInspector();
        centerOnNode(targetId);
        updateHash();
    });

    // High-FPS GPU Pan & Zoom
    stage.addEventListener('pointerdown', e => {
        if (e.target.closest('[data-node-id]') || e.target.closest('button')) return;
        state.dragging = true;
        state.movedDuringDrag = false;
        state.dragStart = { x: e.clientX, y: e.clientY, tx: state.tx, ty: state.ty };
        stage.classList.add('is-grabbing');
        stage.setPointerCapture?.(e.pointerId);
    });

    stage.addEventListener('pointermove', e => {
        if (!state.dragging) return;
        const dx = e.clientX - state.dragStart.x;
        const dy = e.clientY - state.dragStart.y;
        if (!state.movedDuringDrag && Math.hypot(dx, dy) > 4) state.movedDuringDrag = true;
        state.tx = state.dragStart.tx + dx;
        state.ty = state.dragStart.ty + dy;
        scheduleTransform(false);
    });

    const endDrag = e => {
        if (!state.dragging) return;
        state.dragging = false;
        stage.classList.remove('is-grabbing');
        stage.releasePointerCapture?.(e.pointerId);
    };
    stage.addEventListener('pointerup', endDrag);
    stage.addEventListener('pointercancel', endDrag);

    // Direct wheel zoom in Full Screen; Ctrl/Cmd + wheel zoom in inline mode
    stage.addEventListener(
        'wheel',
        e => {
            if (!state.fullscreen && !e.ctrlKey && !e.metaKey) return;
            e.preventDefault();
            const rect = stage.getBoundingClientRect();
            const mx = e.clientX - rect.left;
            const my = e.clientY - rect.top;
            const delta = clamp(-e.deltaY, -120, 120);
            const factor = Math.exp(delta * 0.0018);
            zoomAt(mx, my, state.scale * factor);
        },
        { passive: false }
    );

    function zoomAt(mx, my, nextScale) {
        const clamped = clamp(nextScale, 0.25, 2.2);
        const ratio = clamped / state.scale;
        state.tx = mx - (mx - state.tx) * ratio;
        state.ty = my - (my - state.ty) * ratio;
        state.scale = clamped;
        scheduleTransform(true);
    }

    document.getElementById('arch-zoom-in')?.addEventListener('click', () => {
        const r = stage.getBoundingClientRect();
        zoomAt(r.width / 2, r.height / 2, state.scale * 1.2);
    });
    document.getElementById('arch-zoom-out')?.addEventListener('click', () => {
        const r = stage.getBoundingClientRect();
        zoomAt(r.width / 2, r.height / 2, state.scale / 1.2);
    });
    document.getElementById('arch-zoom-fit')?.addEventListener('click', () => fitToView());
    document.getElementById('arch-reset')?.addEventListener('click', () => {
        state.search = '';
        if (searchInput) searchInput.value = '';
        state.activeLayers = new Set(Object.keys(LAYERS));
        state.activeEdges = new Set(Object.keys(EDGE_TYPES));
        state.selectedNode = null;
        state.tourIndex = -1;
        renderLayerFilters();
        renderEdgeFilters();
        renderGraph();
        renderInspector();
        renderTourBar();
        fitToView();
        updateHash();
    });
    document.getElementById('arch-export-svg')?.addEventListener('click', exportCurrentSvg);

    copyLinkBtn?.addEventListener('click', async () => {
        updateHash();
        try {
            await navigator.clipboard.writeText(location.href);
            const original = copyLinkBtn.textContent;
            copyLinkBtn.textContent = t('copied');
            setTimeout(() => {
                copyLinkBtn.textContent = original;
            }, 1600);
        } catch {
            // Clipboard blocked
        }
    });

    // Keyboard shortcuts: F toggles Full Screen, Esc exits Full Screen
    window.addEventListener('keydown', e => {
        const tag = document.activeElement?.tagName;
        const typing = tag === 'INPUT' || tag === 'TEXTAREA' || document.activeElement?.isContentEditable;
        if (e.key === 'Escape' && state.fullscreen) {
            e.preventDefault();
            setFullscreen(false);
        } else if (!typing && (e.key === 'f' || e.key === 'F') && !e.ctrlKey && !e.metaKey && !e.altKey) {
            e.preventDefault();
            setFullscreen(!state.fullscreen);
        }
    });

    // Guided tour bindings
    const launchTour = () => {
        if (!state.fullscreen) {
            document.getElementById('explorer')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
        }
        goToTourStep(0);
    };
    startTourBtn?.addEventListener('click', launchTour);
    heroTourBtn?.addEventListener('click', launchTour);
    tourPrevBtn?.addEventListener('click', () => goToTourStep(state.tourIndex - 1));
    tourNextBtn?.addEventListener('click', () => goToTourStep(state.tourIndex + 1));
    tourCloseBtn?.addEventListener('click', () => {
        state.tourIndex = -1;
        renderTourBar();
    });

    langToggle?.addEventListener('click', () => {
        state.lang = state.lang === 'zh' ? 'en' : 'zh';
        try {
            localStorage.setItem(LANG_KEY, state.lang === 'zh' ? 'zh-CN' : 'en');
        } catch {
            // Storage unavailable
        }
        applyTranslations();
    });

    const themeObserver = new MutationObserver(() => {
        renderLayerFilters();
        renderEdgeFilters();
        renderGraph();
        renderInspector();
    });
    themeObserver.observe(document.documentElement, {
        attributes: true,
        attributeFilter: ['data-theme'],
    });

    let resizeRaf = 0;
    window.addEventListener('resize', () => {
        if (resizeRaf) return;
        resizeRaf = requestAnimationFrame(() => {
            resizeRaf = 0;
            moveViewLens(getActiveViewBtn());
            if (state.fullscreen) fitToView();
        });
    });

    // Initial render
    applyTranslations();
    setView(state.view, true);
    requestAnimationFrame(() => {
        fitToView();
        moveViewLens(getActiveViewBtn());
    });

    function clamp(v, min, max) {
        return v < min ? min : v > max ? max : v;
    }

    function truncate(str, max) {
        if (!str || str.length <= max) return str;
        return `${str.slice(0, max - 1)}…`;
    }

    function escapeHtml(value) {
        return String(value).replace(/[&<>"']/g, ch => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[ch]));
    }
})();
