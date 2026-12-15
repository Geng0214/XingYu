(() => {
    'use strict';
    const page = window.StarPage;
    const {node, clock, petPanel, open, entrance, reveal, setupTheme} = window.StarKit;
    const el = (id) => document.getElementById(id);

    const renderHero = (data) => {
        const count = data.messages.length;
        el('hero-lede').textContent = count > 0
            ? `和${data.focus.roleName}的最近 ${count} 条消息。`
            : '还没有消息。打开一段对话后，这里会显示最近的消息。';
    };

    const renderThread = (data) => {
        const messages = data.messages;
        el('thread-count').textContent = String(messages.length);
        const host = el('thread');
        host.replaceChildren();
        if (messages.length === 0) {
            host.append(node('p', 'empty', '还没有消息。'));
            return;
        }
        messages.forEach((message) => {
            const meta = [node('span', 'bubble-time', clock(message.at, data.today))];
            if (message.truncated) meta.push(node('span', 'chip', '已截断'));
            const row = node('div', 'bubble-row', [
                node('p', 'bubble', message.text),
                node('p', 'bubble-meta', meta)
            ]);
            row.setAttribute('data-from', message.from);
            row.setAttribute('data-enter', '');
            host.append(row);
        });
    };

    const render = (data) => {
        renderHero(data);
        renderThread(data);
        el('pet').replaceChildren(petPanel(data.pet, data.today));
        entrance();
        reveal();
    };

    document.querySelectorAll('[data-open]').forEach((button) => {
        button.addEventListener('click', () => open(button.dataset.open));
    });

    setupTheme(el('theme'), 'night');
    page.subscribe(render);
    page.ready().then(render);
    document.addEventListener('visibilitychange', () => {
        if (!document.hidden) page.refresh().then(render);
    });
})();
