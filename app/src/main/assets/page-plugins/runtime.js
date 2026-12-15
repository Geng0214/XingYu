(() => {
    'use strict';
    // Injected at document start for every page plugin. The Android host installs window.StarPageHost
    // through WebViewCompat.addWebMessageListener, so no application object is exposed by reflection.
    const bridge = window.StarPageHost;
    if (!bridge) throw new Error('StarPageHost 不可用：页面插件只能在星语里打开');
    const post = bridge.postMessage.bind(bridge);
    const listeners = new Set();
    const waiting = new Map();
    let sequence = 0;
    let current = null;

    bridge.onmessage = ({data}) => {
        const message = JSON.parse(data);
        if (message.type === 'push') {
            current = message.data;
            listeners.forEach((listener) => listener(current));
            return;
        }
        const pending = waiting.get(message.id);
        if (pending === undefined) return;
        waiting.delete(message.id);
        if (message.ok) pending.resolve(message.data);
        else pending.reject(new Error(message.reason));
    };

    const request = (type, extra) => new Promise((resolve, reject) => {
        const id = ++sequence;
        waiting.set(id, {resolve, reject});
        post(JSON.stringify(Object.assign({id, type}, extra)));
    });

    const pull = () => request('snapshot').then((data) => {
        current = data;
        return data;
    });

    window.StarPage = {
        // Resolves with the first snapshot; the page renders once it settles.
        ready: pull,
        // Asks the host to rebuild the snapshot; use when the page becomes visible again.
        refresh: pull,
        // Pushes arrive through the host reply channel whenever the app state changes.
        subscribe(listener) {
            listeners.add(listener);
            return () => listeners.delete(listener);
        },
        // target: 'chat' | 'chat:<roleId>' | 'planner'. Rejects when the host refuses it.
        open(target) {
            return request('open', {target});
        }
    };
})();
