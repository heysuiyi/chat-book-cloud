const oauthReturnKey = 'login:oauth-return';

export function loginLocation(route) {
    return {
        name: 'Login',
        query: route.name && route.name !== 'Login' ? { next: route.fullPath } : {}
    };
}

export function resolveLoginReturn(router, next) {
    if (typeof next !== 'string' || !next.startsWith('/')) return '/';

    try {
        const path = decodeURIComponent(next.split(/[?#]/, 1)[0]);
        if (path.startsWith('//') || /[\\\x00-\x20\x7f]/.test(path)) return '/';

        const url = new URL(next, window.location.origin);
        if (url.origin !== window.location.origin || url.pathname.startsWith('//')) return '/';

        const target = router.resolve(url.pathname + url.search + url.hash);
        if (target.name && target.name !== 'Login') return target.fullPath;
    } catch {
        return '/';
    }
    return '/';
}

export function rememberOAuthReturn(destination) {
    try {
        sessionStorage.setItem(oauthReturnKey, destination);
    } catch {
        // OAuth remains usable when session storage is unavailable.
    }
}

export function takeOAuthReturn() {
    try {
        const destination = sessionStorage.getItem(oauthReturnKey);
        sessionStorage.removeItem(oauthReturnKey);
        return destination;
    } catch {
        return null;
    }
}
