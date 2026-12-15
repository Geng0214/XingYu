(() => {
    'use strict';
    const page = window.StarPage;
    const {node, icon, clock, open, entrance, reveal, setupTheme, KIND_LABELS} = window.StarKit;
    const el = (id) => document.getElementById(id);
    const KINDS = ['event', 'task', 'anniversary'];
    // 折叠状态放在脚本里：宿主推送新数据会重建列表，状态不能只存在节点上。
    const collapsed = new Set();

    const itemRow = (item, isNext) => {
        const body = [node('span', 'row-title', item.title)];
        const meta = item.completed ? '已完成' : item.note;
        if (meta !== '') body.push(node('span', 'row-meta', meta));
        const children = [node('span', 'row-time', item.timeText), node('span', 'row-body', body)];
        if (isNext) children.push(node('span', 'chip chip-strong', '下一项'));
        const row = node('button', 'row', children);
        row.type = 'button';
        row.setAttribute('data-done', String(item.completed));
        row.addEventListener('click', () => open('planner'));
        return row;
    };

    const group = (kind, items, nextItem) => {
        const isOpen = !collapsed.has(kind);
        const head = node('button', 'group-head', [
            node('span', 'group-title', KIND_LABELS[kind]),
            node('span', 'section-count', String(items.length)),
            node('span', 'group-chevron', [icon('chevron', 18)])
        ]);
        head.type = 'button';
        head.setAttribute('aria-expanded', String(isOpen));
        head.setAttribute('aria-controls', `group-${kind}`);
        const body = node('div', 'group-body', [
            node('div', 'group-inner', items.map((item) => itemRow(item, item === nextItem)))
        ]);
        body.id = `group-${kind}`;
        const section = node('section', 'group', [head, body]);
        section.setAttribute('data-open', String(isOpen));
        head.addEventListener('click', () => {
            const expanded = collapsed.has(kind);
            if (expanded) collapsed.delete(kind);
            else collapsed.add(kind);
            section.setAttribute('data-open', String(expanded));
            head.setAttribute('aria-expanded', String(expanded));
        });
        return section;
    };

    const renderHero = (data) => {
        const items = data.planner.items;
        const done = items.filter((item) => item.completed).length;
        el('hero-lede').textContent = items.length === 0
            ? '今天没有安排。可以打开日程添加一条。'
            : `共 ${items.length} 项，已完成 ${done} 项。`;
    };

    const renderBoard = (data) => {
        const items = [...data.planner.items].sort((a, b) => a.startsAt - b.startsAt);
        el('board-count').textContent = String(items.length);
        const overdue = data.planner.overdueCount;
        el('overdue').hidden = overdue === 0;
        el('overdue-text').textContent = `有 ${overdue} 项逾期待办还没有完成。`;
        const host = el('board');
        host.replaceChildren();
        if (items.length === 0) {
            host.append(node('p', 'empty', '今天没有安排。'));
            return;
        }
        const nextItem = items.find((item) => !item.completed);
        KINDS.forEach((kind) => {
            const groupItems = items.filter((item) => item.kind === kind);
            if (groupItems.length > 0) host.append(group(kind, groupItems, nextItem));
        });
    };

    const renderMessages = (data) => {
        const messages = data.messages;
        el('messages-count').textContent = String(messages.length);
        const host = el('messages');
        host.replaceChildren();
        if (messages.length === 0) {
            host.append(node('p', 'empty', '还没有消息。'));
            return;
        }
        messages.forEach((message) => {
            const head = [
                node('span', 'msg-who', message.from === 'you' ? '我' : data.focus.roleName),
                node('span', 'msg-time', clock(message.at, data.today))
            ];
            if (message.truncated) head.push(node('span', 'chip', '已截断'));
            host.append(node('div', 'msg', [
                node('p', 'msg-head', head),
                node('p', 'msg-text', message.text)
            ]));
        });
    };

    const render = (data) => {
        renderHero(data);
        renderBoard(data);
        renderMessages(data);
        entrance();
        reveal();
    };

    document.querySelectorAll('[data-open]').forEach((button) => {
        button.addEventListener('click', () => open(button.dataset.open));
    });

    setupTheme(el('theme'), 'day');
    page.subscribe(render);
    page.ready().then(render);
    document.addEventListener('visibilitychange', () => {
        if (!document.hidden) page.refresh().then(render);
    });
})();
