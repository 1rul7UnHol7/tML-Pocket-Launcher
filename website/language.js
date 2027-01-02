// Explicit language URLs also work when scripts or preference storage are disabled.
(() => {
    const switcher = document.querySelector('.language-link');
    if (!switcher) return;
    const key = 'tml-pocket-launcher.website.language';
    const destination = new URL(switcher.href);

    if (location.pathname.endsWith('/')) {
        let preference;
        try {
            preference = localStorage.getItem(key);
        } catch {
            // Some browsers disable storage in private windows.
        }
        if (preference?.toLowerCase().startsWith('zh')) {
            destination.search = location.search;
            destination.hash = location.hash;
            location.replace(destination);
            return;
        }
    }

    function updateLink() {
        destination.hash = location.hash;
        destination.search = location.search;
        switcher.href = destination.href;
    }
    updateLink();
    window.addEventListener('hashchange', updateLink);
    switcher.addEventListener('click', () => {
        try {
            localStorage.setItem(key, switcher.hreflang);
        } catch {
            // The link itself still selects the language.
        }
    });
})();

// Appearance switcher (Light / Dark / Auto, synced with <liquid-glass>)
(() => {
    const toggle = document.getElementById('theme-toggle');
    if (!toggle) return;
    const key = 'tml-pocket-launcher.website.theme';
    const order = ['auto', 'light', 'dark'];
    const mql = window.matchMedia?.('(prefers-color-scheme: dark)');
    const themeMeta = document.querySelector('meta[name="theme-color"]');

    function readMode() {
        try {
            const saved = localStorage.getItem(key);
            if (order.includes(saved)) return saved;
        } catch {
            // Storage unavailable
        }
        return 'auto';
    }

    function applyMode(mode) {
        const effective = mode === 'auto' ? (mql?.matches ? 'dark' : 'light') : mode;
        document.documentElement.setAttribute('data-theme', effective);
        toggle.dataset.mode = mode;

        const icons = toggle.querySelectorAll('[data-theme-icon]');
        for (const icon of icons) {
            icon.hidden = icon.dataset.themeIcon !== mode;
        }

        const label = toggle.dataset[`label${mode[0].toUpperCase()}${mode.slice(1)}`];
        if (label) {
            toggle.setAttribute('aria-label', label);
            toggle.title = label;
        }

        if (themeMeta) {
            themeMeta.setAttribute('content', effective === 'dark' ? '#0a0f1a' : '#edf2f8');
        }
    }

    let mode = readMode();
    applyMode(mode);

    toggle.addEventListener('click', () => {
        mode = order[(order.indexOf(mode) + 1) % order.length];
        try {
            localStorage.setItem(key, mode);
        } catch {
            // Ignore storage failures
        }
        applyMode(mode);
    });

    mql?.addEventListener?.('change', () => {
        if (mode === 'auto') applyMode('auto');
    });
})();

// Sliding GlassTabBar lens for top navigation & scroll-spy
(() => {
    const nav = document.querySelector('.nav-links');
    const lens = nav?.querySelector('.nav-lens');
    if (!nav || !lens) return;
    const links = [...nav.querySelectorAll('a')];
    if (!links.length) return;

    let activeLink = links[0];

    function moveLens(target) {
        if (!target || nav.offsetParent === null) return;
        const navRect = nav.getBoundingClientRect();
        const rect = target.getBoundingClientRect();
        lens.style.width = `${rect.width}px`;
        lens.style.transform = `translate3d(${rect.left - navRect.left}px, 0, 0)`;
        lens.classList.add('visible');
    }

    function setActive(target) {
        activeLink = target;
        for (const link of links) {
            link.classList.toggle('is-active', link === target);
        }
        moveLens(target);
    }

    for (const link of links) {
        link.addEventListener('pointerenter', () => moveLens(link));
        link.addEventListener('focus', () => moveLens(link));
        link.addEventListener('click', () => setActive(link));
    }
    nav.addEventListener('pointerleave', () => moveLens(activeLink));
    window.addEventListener('resize', () => moveLens(activeLink));

    const sectionPairs = links
        .map(link => {
            const hash = link.getAttribute('href');
            if (!hash || !hash.startsWith('#')) return null;
            const section = document.querySelector(hash);
            return section ? { link, section } : null;
        })
        .filter(Boolean);

    if (sectionPairs.length && 'IntersectionObserver' in window) {
        const observer = new IntersectionObserver(entries => {
            const visible = entries
                .filter(entry => entry.isIntersecting)
                .sort((a, b) => b.intersectionRatio - a.intersectionRatio);
            if (visible.length) {
                const match = sectionPairs.find(pair => pair.section === visible[0].target);
                if (match) setActive(match.link);
            }
        }, { rootMargin: '-25% 0px -55% 0px', threshold: [0.1, 0.35, 0.6] });

        for (const pair of sectionPairs) observer.observe(pair.section);
    }

    requestAnimationFrame(() => setActive(activeLink));
})();

// Mobile navigation drawer
(() => {
    const btn = document.getElementById('mobile-menu-toggle');
    const drawer = document.getElementById('mobile-drawer');
    if (!btn || !drawer) return;

    function setOpen(open) {
        btn.setAttribute('aria-expanded', String(open));
        drawer.hidden = !open;
    }

    btn.addEventListener('click', () => setOpen(drawer.hidden));
    drawer.addEventListener('click', event => {
        if (event.target.closest('a')) setOpen(false);
    });
    window.addEventListener('keydown', event => {
        if (event.key === 'Escape' && !drawer.hidden) setOpen(false);
    });
})();

// Updates filter bar (GlassTabBar sliding pill + build.mjs news-item filtering)
(() => {
    const filters = document.querySelector('.news-filters');
    const entries = [...document.querySelectorAll('.news-item')];
    if (!filters ||
        !entries.some(entry => entry.dataset.kind === 'release') ||
        !entries.some(entry => entry.dataset.kind === 'development')) return;

    filters.hidden = false;
    const buttons = [...filters.querySelectorAll('button')];
    const lens = filters.querySelector('.filter-lens');

    function moveFilterLens(button) {
        if (!lens || !button) return;
        const barRect = filters.getBoundingClientRect();
        const rect = button.getBoundingClientRect();
        lens.style.width = `${rect.width}px`;
        lens.style.transform = `translate3d(${rect.left - barRect.left}px, 0, 0)`;
    }

    for (const button of buttons) {
        button.addEventListener('click', () => {
            for (const other of buttons) other.setAttribute('aria-pressed', String(other === button));
            for (const entry of entries) {
                entry.hidden = button.dataset.filter !== 'all' && entry.dataset.kind !== button.dataset.filter;
            }
            moveFilterLens(button);
        });
    }

    window.addEventListener('resize', () => {
        const active = buttons.find(b => b.getAttribute('aria-pressed') === 'true') ?? buttons[0];
        moveFilterLens(active);
    });
    requestAnimationFrame(() => {
        const active = buttons.find(b => b.getAttribute('aria-pressed') === 'true') ?? buttons[0];
        moveFilterLens(active);
    });
})();
