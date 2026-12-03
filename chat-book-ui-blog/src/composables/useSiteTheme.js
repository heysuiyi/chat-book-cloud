import { computed, readonly, ref } from 'vue';

export const DEFAULT_SITE_THEME = 'light';
export const SITE_THEME_STORAGE_KEY = 'chat-book-site-theme';

export const SITE_THEME_OPTIONS = Object.freeze([
    {
        id: 'light',
        name: '冷色现代',
        description: '冷调导航、现代文章层次和深色代码面板，适合作为系统默认主题。',
        preview: 'linear-gradient(135deg, #dbeafe 0%, #e0e7ff 52%, #ffffff 100%)',
        accent: '#4f46e5'
    },
    {
        id: 'reading',
        name: '暖纸阅读',
        description: '将导航、页面背景和文章正文统一切换到纸感暖色阅读风格。',
        preview: 'linear-gradient(135deg, #f2dccb 0%, #fbf0e4 55%, #fffdf9 100%)',
        accent: '#c86143'
    },
    {
        id: 'dark',
        name: '深色主题',
        description: '深色背景搭配浅色文字，适合在较暗的环境中阅读与创作。',
        preview: 'linear-gradient(135deg, #171717 0%, #1c1c1c 55%, #282828 100%)',
        accent: '#c3aaf5'
    }
]);

const ARTICLE_THEME_BY_SITE_THEME = Object.freeze({
    light: 'light',
    reading: 'reading',
    dark: 'dark'
});

const activeTheme = ref(DEFAULT_SITE_THEME);

const normalizeSiteTheme = (themeId) => {
    if (SITE_THEME_OPTIONS.some((option) => option.id === themeId)) {
        return themeId;
    }

    return DEFAULT_SITE_THEME;
};

const syncDomTheme = (themeId) => {
    if (typeof document === 'undefined') {
        return;
    }

    document.documentElement.setAttribute('data-theme', themeId);
};

export const setSiteTheme = (themeId, { persist = true } = {}) => {
    const resolvedTheme = normalizeSiteTheme(themeId);
    activeTheme.value = resolvedTheme;
    syncDomTheme(resolvedTheme);

    if (persist && typeof window !== 'undefined') {
        try {
            window.localStorage.setItem(SITE_THEME_STORAGE_KEY, resolvedTheme);
        } catch {
            // Keep the theme active for this visit when storage is unavailable.
        }
    }

    return resolvedTheme;
};

export const initSiteTheme = () => {
    let storedTheme;
    if (typeof window !== 'undefined') {
        try {
            storedTheme = window.localStorage.getItem(SITE_THEME_STORAGE_KEY);
        } catch {
            // Use the default theme when storage is unavailable.
        }
    }
    return setSiteTheme(storedTheme, { persist: false });
};

export function useSiteTheme() {
    return {
        siteTheme: readonly(activeTheme),
        articleTheme: computed(() => ARTICLE_THEME_BY_SITE_THEME[activeTheme.value] || ''),
        themeOptions: SITE_THEME_OPTIONS,
        setSiteTheme
    };
}
