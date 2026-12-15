(() => {
    'use strict';
    const page = window.StarPage;
    const {node, clock, weekdayOf, petPanel, say, open, entrance, reveal, setupTheme, KIND_LABELS} = window.StarKit;
    const el = (id) => document.getElementById(id);

    const stat = (value, label) => node('div', 'stat', [
        node('p', 'stat-value', String(value)),
        node('p', 'stat-label', label)
    ]);

    const renderHero = (data) => {
        const [, month, day] = data.today.split('-').map(Number);
        el('hero-title').textContent = `${month} 月 ${day} 日`;
        const weekday = weekdayOf(data.today);
        const count = data.planner.items.length;
        const plans = count > 0 ? `今天有 ${count} 项安排` : '今天没有安排';
        el('hero-lede').textContent = data.focus.roleName
            ? `${weekday}，${data.focus.roleName}在等你，${plans}。`
            : `${weekday}。还没有打开对话，打开一段对话后这里会显示当天的安排。`;
    };

    const renderStats = (data) => {
        const items = data.planner.items;
        const done = items.filter((item) => item.completed).length;
        el('stats').replaceChildren(
            stat(items.length, '今日安排'),
            stat(done, '已完成'),
            stat(data.planner.overdueCount, '逾期待办'),
            stat(data.roles.length, '角色')
        );
    };

    const renderPlanner = (data) => {
        const items = data.planner.items;
        el('planner-count').textContent = String(items.length);
        const host = el('planner');
        host.replaceChildren();
        if (items.length === 0) {
            host.append(node('p', 'empty', '今天没有安排。'));
            return;
        }
        const next = items.find((item) => !item.completed);
        items.forEach((item) => {
            const meta = [KIND_LABELS[item.kind]];
            if (item.completed) meta.push('已完成');
            if (item.note !== '') meta.push(item.note);
            const children = [
                node('span', 'row-time', item.timeText),
                node('span', 'row-body', [
                    node('span', 'row-title', item.title),
                    node('span', 'row-meta', meta.join(' · '))
                ])
            ];
            if (item === next) children.push(node('span', 'chip chip-strong', '下一项'));
            const row = node('button', 'row', children);
            row.type = 'button';
            row.setAttribute('data-done', String(item.completed));
            row.addEventListener('click', () => open('planner'));
            host.append(row);
        });
    };

    const renderRoles = (data) => {
        const roles = data.roles;
        el('roles-count').textContent = String(roles.length);
        const host = el('roles');
        host.replaceChildren();
        if (roles.length === 0) {
            host.append(node('p', 'empty', '还没有角色。'));
            return;
        }
        roles.forEach((role) => {
            const avatar = node('span', 'avatar', role.initial);
            avatar.style.setProperty('--role-accent', role.accent);
            const children = [
                avatar,
                node('span', 'row-body', [
                    node('span', 'row-title', role.name),
                    node('span', 'row-meta', role.hasChat ? (role.preview === '' ? '还没有消息' : role.preview) : '还没有聊天')
                ])
            ];
            if (role.previewAt !== null) children.push(node('span', 'row-time', clock(role.previewAt, data.today)));
            const row = node('button', 'row', children);
            row.type = 'button';
            row.addEventListener('click', () => {
                if (role.hasChat) open(`chat:${role.id}`);
                else say('这个角色还没有聊天记录。');
            });
            host.append(row);
        });
    };

    const renderPet = (data) => {
        el('pet').replaceChildren(petPanel(data.pet, data.today));
    };

    const render = (data) => {
        renderHero(data);
        renderStats(data);
        renderPlanner(data);
        renderRoles(data);
        renderPet(data);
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
